"""Short-lived SSH helper. No installation or persistent service on the remote host."""
import contextlib
import fnmatch
import hashlib
import json
import os
import re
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


def read(path, directory=None):
    info = os.lstat(path, dir_fd=directory)
    if not stat.S_ISREG(info.st_mode) or info.st_size > limit:
        return None
    with os.fdopen(os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK, dir_fd=directory), "rb") as stream:
        data = stream.read(limit + 1)
    if len(data) > limit or b"\x00" in data:
        return None
    try:
        return data.decode("utf-8")
    except UnicodeDecodeError:
        return None


def portable(name):
    return (name and allowed(name) and not name.endswith((" ", "."))
            and not re.search(r'[\x00-\x1f\x7f-\x9f\ud800-\udfff/\\:*?"<>|]', name)
            and not re.match(r'(?i)^(con|prn|aux|nul|com[1-9]|lpt[1-9])(\.|$)', name))


@contextlib.contextmanager
def directory_fd(folder):
    flags = os.O_DIRECTORY | os.O_RDONLY | os.O_NOFOLLOW
    fd = os.open(".", flags)
    try:
        if folder:
            for part in folder.split("/"):
                if not portable(part):
                    fail("Unsupported remote folder.")
                child = os.open(part, flags, dir_fd=fd)
                os.close(fd)
                fd = child
        yield fd
    finally:
        os.close(fd)


def version(info):
    values = (info.st_dev, info.st_ino, info.st_mode, info.st_size, info.st_ctime_ns, info.st_mtime_ns)
    return hashlib.sha256(str(values).encode()).hexdigest()


# Explorer operations
def entry_row(name, info):
    folder = stat.S_ISDIR(info.st_mode)
    if not portable(name) or not folder and (not stat.S_ISREG(info.st_mode) or info.st_size > limit):
        return None
    return {"name": name, "folder": folder, "bytes": 0 if folder else info.st_size, "version": version(info)}


TRASH = ".jetaprog-trash"
SLOT = re.compile(r"[0-9]{13}-[0-9a-f]{32}")


@contextlib.contextmanager
def private_child(parent, name):
    fd = os.open(name, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW, dir_fd=parent)
    try:
        info = os.fstat(fd)
        if info.st_uid != os.geteuid() or info.st_mode & 0o077:
            fail("Trash must be a private directory owned by the SSH user.")
        yield fd
    finally:
        os.close(fd)


def trash_rows(directory):
    rows = []
    skipped = 0
    try:
        os.lstat(TRASH, dir_fd=directory)
    except FileNotFoundError:
        return rows, skipped
    with private_child(directory, TRASH) as trash:
        for slot in os.listdir(trash):
            if not SLOT.fullmatch(slot):
                skipped += 1
                continue
            try:
                with private_child(trash, slot) as saved:
                    names = os.listdir(saved)
                    if len(names) == 1:
                        row = entry_row(names[0], os.lstat(names[0], dir_fd=saved))
                        if row:
                            rows.append(dict(row, slot=slot))
                            continue
            except OSError:
                pass
            skipped += 1
    rows.sort(key=lambda row: row["slot"], reverse=True)
    return rows, skipped


def rename_exclusive(parent, entry, dest, name):
    # A separate existence check followed by POSIX rename can overwrite a concurrent creation.
    import ctypes
    libc = ctypes.CDLL(None, use_errno=True)
    if sys.platform == "darwin" and hasattr(libc, "renameatx_np"):
        rename, flag = libc.renameatx_np, 4  # RENAME_EXCL
    elif sys.platform.startswith("linux") and hasattr(libc, "renameat2"):
        rename, flag = libc.renameat2, 1  # RENAME_NOREPLACE
    else:
        fail("This host does not support safe moves without overwriting.")
    source = entry["name"]
    row = entry_row(source, os.lstat(source, dir_fd=parent))
    if not row or row["version"] != entry["version"] or row["folder"] != entry["folder"]:
        fail("The source changed. Refresh the folder before trying again.")
    if rename(parent, os.fsencode(source), dest, os.fsencode(name), flag) != 0:
        code = ctypes.get_errno()
        raise OSError(code, os.strerror(code))


def manage(folder, change):
    import time
    import uuid
    kind = change["kind"]
    entry = change.get("entry")
    value = change.get("value", "")
    if entry and not portable(entry["name"]):
        fail("Invalid source name.")
    if kind in ("FILE", "FOLDER", "RENAME", "RESTORE") and not portable(value):
        fail("Invalid destination name.")
    with directory_fd(folder) as parent:
        if kind == "FILE":
            flags = os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW
            os.close(os.open(value, flags, 0o600, dir_fd=parent))
        elif kind == "FOLDER":
            os.mkdir(value, 0o700, dir_fd=parent)
        elif kind == "RENAME":
            rename_exclusive(parent, entry, parent, value)
        elif kind == "MOVE":
            with directory_fd(value) as dest:
                rename_exclusive(parent, entry, dest, entry["name"])
        elif kind == "DELETE":
            try:
                os.mkdir(TRASH, 0o700, dir_fd=parent)
            except FileExistsError:
                pass
            with private_child(parent, TRASH) as trash:
                slot = str(int(time.time() * 1000)) + "-" + uuid.uuid4().hex
                os.mkdir(slot, 0o700, dir_fd=trash)
                try:
                    with private_child(trash, slot) as saved:
                        rename_exclusive(parent, entry, saved, entry["name"])
                finally:
                    # Only an empty slot from a failed operation can be removed.
                    with contextlib.suppress(OSError):
                        os.rmdir(slot, dir_fd=trash)
        elif kind == "RESTORE":
            slot = entry.get("slot", "")
            if not SLOT.fullmatch(slot):
                fail("Invalid Trash item.")
            with private_child(parent, TRASH) as trash:
                with private_child(trash, slot) as saved:
                    rename_exclusive(saved, entry, parent, value)
                with contextlib.suppress(OSError):
                    os.rmdir(slot, dir_fd=trash)
        else:
            fail("Unknown file operation.")


def list_folder(query):
    folder = query["folder"]
    offset = query["offset"]
    count = query["limit"]
    rows = []
    skipped = 0
    with directory_fd(folder) as directory:
        if query.get("trash"):
            rows, skipped = trash_rows(directory)
        else:
            with os.scandir(directory) as entries:
                for entry in entries:
                    if entry.name == TRASH:
                        continue
                    try:
                        row = entry_row(entry.name, entry.stat(follow_symlinks=False))
                    except FileNotFoundError:
                        continue
                    if row:
                        rows.append(row)
                    else:
                        skipped += 1
            rows.sort(key=lambda row: (not row["folder"], row["name"].casefold(), row["name"]))
    return {"page": {"entries": rows[offset:offset + count], "total": len(rows)}, "skipped": skipped}


def utf16_size(value):
    return len(value.encode("utf-16-le")) // 2


def text_matches(text, pattern):
    # Compose uses UTF-16 offsets. Preserve the file's original line endings and supplementary characters.
    cursor = offset = column = 0
    line = 1
    for match in pattern.finditer(text):
        start, end = match.span()
        gap = text[cursor:start]
        units = utf16_size(gap)
        breaks = gap.count("\n") + gap.count("\r") - gap.count("\r\n")
        line += breaks
        column = utf16_size(gap[max(gap.rfind("\n"), gap.rfind("\r")) + 1:]) if breaks else column + units
        offset += units
        prefix = text[max(0, start - 48):start].rpartition("\n")[2].rpartition("\r")[2]
        suffix = text[end:end + 72].partition("\n")[0].partition("\r")[0]
        yield dict(line=line, column=column + 1, offset=offset, prefix=prefix, match=match.group(), suffix=suffix)
        cursor = start


def search_files(query):
    expression = re.escape(query["term"])
    if query["word"]:
        expression = r"(?<!\w)" + expression + r"(?!\w)"
    pattern = re.compile(expression, 0 if query["caseSensitive"] else re.IGNORECASE)
    masks = [item.strip().casefold() for item in query["mask"].split(",") if item.strip()]
    remaining = 20000
    budget = 64 * 1024 * 1024
    stats = dict(hits=[], checked=0, skipped=0, limited=False)
    pending = [query["folder"]]
    while pending:
        folder = pending.pop()
        try:
            with directory_fd(folder) as directory:
                with os.scandir(directory) as entries:
                    names = []
                    for entry in entries:
                        if remaining == 0:
                            stats["limited"] = True
                            break
                        remaining -= 1
                        names.append(entry.name)
                children = []
                for name in sorted(names):
                    if not portable(name):
                        stats["skipped"] += 1
                        continue
                    path = folder + "/" + name if folder else name
                    try:
                        info = os.lstat(name, dir_fd=directory)
                        if stat.S_ISDIR(info.st_mode):
                            if query["recursive"]:
                                children.append(path)
                            continue
                        if not stat.S_ISREG(info.st_mode) or info.st_size > limit:
                            stats["skipped"] += 1
                            continue
                        if masks and not any(fnmatch.fnmatchcase(name.casefold(), mask) for mask in masks):
                            continue
                        if query["contents"]:
                            if info.st_size > budget:
                                stats["limited"] = True
                                return {"results": stats}
                            budget -= info.st_size
                            text = read(name, directory)
                            if text is None or version(os.lstat(name, dir_fd=directory)) != version(info):
                                stats["skipped"] += 1
                                continue
                            matches = text_matches(text, pattern)
                        else:
                            match = pattern.search(name)
                            matches = [dict(line=0, column=0, offset=0, prefix=name[:match.start()],
                                            match=match.group(), suffix=name[match.end():])] if match else []
                        stats["checked"] += 1
                        for hit in matches:
                            if len(stats["hits"]) >= 200:
                                stats["limited"] = True
                                return {"results": stats}
                            stats["hits"].append(dict(hit, path=path, version=version(info)))
                    except OSError:
                        stats["skipped"] += 1
                pending.extend(reversed(children))
        except OSError:
            if folder == query["folder"]:
                fail("Could not search this folder. Refresh the listing and check permissions.")
            stats["skipped"] += 1
        if not remaining and pending:
            stats["limited"] = True
            break
    return {"results": stats}


def file_status(path):
    folder, _, name = path.rpartition("/")
    if path.startswith("/") or not portable(name):
        fail("Unsupported remote path.")
    status = {"path": path}
    try:
        with directory_fd(folder) as directory:
            info = os.lstat(name, dir_fd=directory)
            if stat.S_ISREG(info.st_mode) and info.st_size <= limit:
                status["version"] = version(info)
    except (FileNotFoundError, NotADirectoryError):
        pass
    return {"status": status}


def selected_file(path):
    folder, _, name = path.rpartition("/")
    if path.startswith("/") or not portable(name):
        fail("Unsupported remote path.")
    with directory_fd(folder) as directory:
        try:
            info = os.lstat(name, dir_fd=directory)
            text = read(name, directory)
            if version(os.lstat(name, dir_fd=directory)) != version(info):
                fail("A remote file changed while being read. Try again.")
            executable = bool(info.st_mode & 0o111)
        except FileNotFoundError:
            fail("A remote file was removed. Refresh the folder.")
        if text is None:
            fail("Cannot read " + path[:100] + ". Choose UTF-8 text up to 1 MiB.")
        return {"path": path, "text": text, "executable": executable, "version": version(info)}


def selected_files(paths):
    if len(paths) > request["maxFiles"]:
        fail("Select fewer files.")
    files = []
    size = 0
    for path in paths:
        item = selected_file(path)
        size += len(item["text"].encode("utf-8"))
        if size > request["maxTotal"]:
            fail("Select up to 12 MiB of text.")
        files.append(item)
    return {"files": files}


def verify(expected):
    if root != request["resolved"]:
        fail("The remote directory moved. Compare again.")
    for path, digest in expected.items():
        parts = path.split("/")
        if not all(name and allowed(name) for name in parts):
            fail("Unsupported remote path.")
        text = selected_file(path)["text"]
        if hashlib.sha256(text.encode("utf-8")).hexdigest() != digest:
            fail("A remote file changed. Compare again before downloading.")


def upload(change):
    parts = change["path"].split("/")
    if not all(portable(name) for name in parts):
        fail("Unsupported remote path.")
    expected = change.get("expected")
    if expected is not None:
        # Replacing a reviewed file must never recreate a removed directory.
        with directory_fd("/".join(parts[:-1])) as parent:
            os.fchdir(parent)
    else:
        for name in parts[:-1]:
            if not os.path.lexists(name):
                os.mkdir(name)
            if not stat.S_ISDIR(os.lstat(name).st_mode):
                fail("A remote directory changed. Compare again.")
            os.chdir(name)
    name = parts[-1]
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
            info = os.lstat(name) if os.path.lexists(name) else None
            current = read(name) if info is not None else None
            if (current is None or hashlib.sha256(current.encode("utf-8")).hexdigest() != expected
                    or (change.get("version") and change["version"] != version(info))):
                fail("The remote file changed. Review it again before saving.")
            os.chmod(temp, info.st_mode & 0o777)
            latest = os.lstat(name)
            if not os.path.samestat(info, latest) or info.st_ctime_ns != latest.st_ctime_ns:
                fail("The remote file changed. Review it again before saving.")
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
    if request.get("resolved") is not None and root != request["resolved"]:
        fail("The remote directory moved. Reopen the workspace.")
    if request.get("checkPath") is not None:
        result = file_status(request["checkPath"])
    elif request.get("search") is not None:
        result = search_files(request["search"])
    elif request.get("listing") is not None:
        change = request.get("change")
        if change:
            if root != request.get("resolved"):
                fail("Reopen the workspace before making changes.")
            try:
                manage(request["listing"]["folder"], change)
            except FileExistsError:
                fail("The destination already exists. Choose another name.")
            except FileNotFoundError:
                fail("The source or destination folder is missing. Refresh and check the paths.")
            except OSError:
                fail("Could not change this item. Check permissions, folder paths and filesystem support.")
        try:
            result = list_folder(request["listing"])
        except OSError:
            if not change:
                raise
            result = {"error": "Folder changed but could not be refreshed."}
        if change:
            result["changed"] = True
    elif request.get("paths"):
        result = selected_files(request["paths"])
    elif request.get("upload"):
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
