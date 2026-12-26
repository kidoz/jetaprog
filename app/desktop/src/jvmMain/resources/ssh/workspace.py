"""Short-lived SSH helper. No installation or persistent service on the remote host."""
import hashlib
import json
import os
import shutil
import stat
import subprocess
import sys
import tempfile


def fail(message):
    print(json.dumps({"error": message}))
    sys.exit(0)


request = json.load(sys.stdin)
root = os.path.realpath(request["root"])
if not os.path.isdir(root) or root == "/":
    fail("Choose an accessible project directory other than the filesystem root.")
os.chdir(root)
limit = request["maxBytes"]


def allowed(name):
    return (not name.startswith(".") and name not in request["excluded"]
            and not name.lower().endswith(tuple(request["suffixes"])))


def read(path):
    info = os.lstat(path)
    if not stat.S_ISREG(info.st_mode) or info.st_size > limit:
        return None
    with os.fdopen(os.open(path, os.O_RDONLY | os.O_NOFOLLOW), "rb") as stream:
        data = stream.read(limit + 1)
    if len(data) > limit or b"\x00" in data:
        return None
    try:
        return data.decode("utf-8")
    except UnicodeDecodeError:
        return None


def verify(expected):
    if root != request["resolved"]:
        fail("The remote directory moved. Compare again.")
    for path, digest in expected.items():
        parts = path.split("/")
        if not all(name and allowed(name) for name in parts):
            fail("Unsupported remote path.")
        parent = "."
        for name in parts[:-1]:
            parent = os.path.join(parent, name)
            if not stat.S_ISDIR(os.lstat(parent).st_mode):
                fail("A remote directory changed. Compare again.")
        text = read(path) if os.path.lexists(path) else None
        if text is None or hashlib.sha256(text.encode("utf-8")).hexdigest() != digest:
            fail("A remote file changed. Compare again before downloading.")


def upload(change):
    parts = change["path"].split("/")
    if not all(name and allowed(name) for name in parts):
        fail("Unsupported remote path.")
    for name in parts[:-1]:
        if not os.path.lexists(name):
            os.mkdir(name)
        if not stat.S_ISDIR(os.lstat(name).st_mode):
            fail("A remote directory changed. Compare again.")
        os.chdir(name)
    name = parts[-1]
    expected = change.get("expected")
    text = change["text"].encode("utf-8")
    if len(text) > limit:
        fail("This file exceeds the upload limit.")
    fd, temp = tempfile.mkstemp(dir=".")
    try:
        with os.fdopen(fd, "wb") as stream:
            stream.write(text)
        if expected is None:
            if change.get("executable"):
                os.chmod(temp, 0o700)
            try:
                os.link(temp, name)
            except FileExistsError:
                fail("A remote file appeared. Compare again.")
        else:
            current = read(name) if os.path.lexists(name) else None
            if current is None or hashlib.sha256(current.encode("utf-8")).hexdigest() != expected:
                fail("The remote file changed. Compare again before uploading.")
            os.chmod(temp, os.lstat(name).st_mode & 0o777)
            os.replace(temp, name)
    finally:
        if os.path.exists(temp):
            os.unlink(temp)


def memory():
    try:
        if sys.platform.startswith("linux"):
            with open("/proc/meminfo", encoding="ascii") as info:
                values = {row[0]: int(row[1]) * 1024 for row in map(str.split, info)
                          if row[0] in ("MemTotal:", "MemAvailable:")}
            return values["MemTotal:"], values["MemAvailable:"]
        if sys.platform == "darwin":
            total = int(subprocess.check_output(["/usr/sbin/sysctl", "-n", "hw.memsize"], timeout=2))
            stats = subprocess.check_output(["/usr/bin/vm_stat"], timeout=2).decode("ascii").splitlines()
            page_size = int(stats[0].split("page size of ")[1].split()[0])
            free = next(int(line.split()[2].rstrip(".")) for line in stats if line.startswith("Pages free:"))
            return total, free * page_size
    except (OSError, KeyError, ValueError, IndexError, StopIteration, subprocess.SubprocessError):
        pass
    return None, None


def resources():
    disk = shutil.disk_usage(root)
    total, available = memory()
    try:
        load = os.getloadavg()[0]
    except (AttributeError, OSError):
        load = None
    return {"cores": os.cpu_count(), "load": load, "diskTotal": disk.total, "diskFree": disk.free,
            "memoryTotal": total, "memoryAvailable": available, "freeOnly": sys.platform == "darwin"}


def scan():
    files = []
    skipped = 0
    size = 0

    def inaccessible(error):
        raise error

    for base, dirs, names in os.walk(".", onerror=inaccessible):
        dirs[:] = [d for d in dirs if allowed(d) and not os.path.islink(os.path.join(base, d))]
        for name in names:
            path = os.path.join(base, name)
            text = read(path) if allowed(name) else None
            if text is None:
                skipped += 1
                continue
            size += len(text.encode("utf-8"))
            if size > request["maxTotal"] or len(files) >= request["maxFiles"]:
                fail("Workspace too large. Select a smaller remote directory.")
            files.append({"path": path[2:], "text": text, "executable": bool(os.stat(path).st_mode & 0o111)})
    return {"files": files, "skipped": skipped}


try:
    if request.get("upload"):
        if root != request["resolved"]:
            fail("The remote directory moved. Compare again.")
        upload(request["upload"])
        result = {"uploaded": True}
    elif request.get("verify"):
        verify(request["verify"])
        result = {"verified": True}
    elif request.get("resources"):
        result = {"resources": resources()}
    elif request.get("probe"):
        result = {}
    else:
        result = scan()
    result["resolved"] = root
    print(json.dumps(result, ensure_ascii=True))
except OSError:
    fail("Remote filesystem operation failed. Check permissions and compare again.")
