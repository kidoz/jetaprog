# Loaded after workspace_git_common.py. Read Git's actual index stages, including during a rebase.
git_env["GIT_NO_REPLACE_OBJECTS"] = "1"
stale = "The conflict changed on the host."


def read_conflict(path):
    current, head = current_head()
    raw = git("ls-files", "--stage", "-z", "--", path)
    stages = {}
    for entry in raw.split(b"\0"):
        if not entry:
            continue
        metadata, _, name = entry.partition(b"\t")
        mode, oid, stage = metadata.decode("ascii").split()
        if name != path.encode() or stage not in ("1", "2", "3") or stage in stages:
            fail(stale)
        if mode not in ("100644", "100755"):
            fail("Resolve links and submodule conflicts on the host.")
        stages[stage] = (mode, oid)
    if "2" not in stages or "3" not in stages:
        fail("Both file versions are required. Resolve deletions or renames on the host.")
    if stages["2"][0] != stages["3"][0]:
        fail("Resolve conflicting executable modes on the host.")
    attrs = git("check-attr", "-z", "conflict-marker-size", "filter", "working-tree-encoding", "ident",
                "--", path).split(b"\0")[2::3]
    if attrs[0] not in (b"unspecified", b"unset", b"7") or any(a not in (b"unspecified", b"unset") for a in attrs[1:]):
        fail("Resolve custom markers, filters or encoding conversions on the host.")
    folder, _, name = path.rpartition("/")
    with directory_fd(folder) as directory:
        info = os.lstat(name, dir_fd=directory)
        working = read(name, directory)
        if working is None or info.st_nlink != 1:
            fail("Choose a regular UTF-8 working file up to 1 MiB without links.")
        stamp = version(info)
        if stamp != version(os.lstat(name, dir_fd=directory)):
            fail(stale)
    rebase = any(os.path.exists(git("rev-parse", "--git-path", marker).rstrip(b"\n"))
                 for marker in ("rebase-merge", "rebase-apply"))
    key = json.dumps([path, current, head, rebase, stamp, working]).encode()
    review = dict(path=path, token=hashlib.sha256(key + raw).hexdigest(), working=working, rebase=rebase,
                  base=blob(*stages["1"]) if "1" in stages else None,
                  ours=blob(*stages["2"]), theirs=blob(*stages["3"]))
    status = dict(branch=current[len("refs/heads/"):] if current else "(detached)", head=head, entries=[])
    return status, review, info, stages["2"][0]


@contextlib.contextmanager
def locked_index():
    # Build the updated index privately under Git's own lock. Never remove another writer's lock.
    index = os.fsdecode(git("rev-parse", "--git-path", "index").rstrip(b"\n"))
    lock = index + ".lock"
    try:
        fd = os.open(lock, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    except FileExistsError:
        fail("Git index is locked. Wait for the host operation to finish.")
    published = False
    try:
        with os.fdopen(fd, "wb") as target, open(index, "rb") as source:
            shutil.copyfileobj(source, target)
            os.fchmod(target.fileno(), os.fstat(source.fileno()).st_mode & 0o777)
        git_env["GIT_INDEX_FILE"] = os.path.abspath(lock)
        yield
        os.replace(lock, index)
        published = True
    finally:
        git_env.pop("GIT_INDEX_FILE", None)
        if not published and os.path.exists(lock):
            os.unlink(lock)


def resolve(query, path):
    text = query["resolution"]
    data = text.encode("utf-8")
    if len(data) > limit or b"\0" in data or re.search(r"(?m)^(?:<{7,}|>{7,}|\|{7,}|={7,})(?:[ \t].*)?\r?$", text):
        fail("Remove all conflict markers and keep the result within 1 MiB.")
    with locked_index():
        status, review, info, mode = read_conflict(path)
        if review["token"] != query["token"]:
            fail(stale)
        oid = git("hash-object", "-w", "--path=" + path, "--stdin", data=data).strip()
        if git("cat-file", "blob", oid) != data:
            fail("Git would transform the result. Resolve this file on the host.")
        record = mode.encode() + b" " + oid + b" 0\t" + path.encode() + b"\0"
        git("update-index", "-z", "--index-info", data=record)
        if git("ls-files", "--stage", "-z", "--", path) != record:
            fail("Could not verify the resolved index entry.")
        folder, _, name = path.rpartition("/")
        with directory_fd(folder) as directory:
            temp = ".jetaprog-" + os.urandom(16).hex()
            fd = os.open(temp, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600, dir_fd=directory)
            try:
                with os.fdopen(fd, "wb") as stream:
                    stream.write(data)
                    os.fchmod(stream.fileno(), info.st_mode & 0o777)
                current, head = current_head()
                branch = current[len("refs/heads/"):] if current else "(detached)"
                if (head != status["head"] or branch != status["branch"]
                        or version(info) != version(os.lstat(name, dir_fd=directory))
                        or not os.path.samestat(os.fstat(directory), os.stat(folder or "."))):
                    fail(stale)
                os.replace(temp, name, src_dir_fd=directory, dst_dir_fd=directory)
            finally:
                with contextlib.suppress(FileNotFoundError):
                    os.unlink(temp, dir_fd=directory)
    if git("ls-files", "--stage", "-z", "--", path) != record:
        fail("Index change unconfirmed. Verify the file on the host.")
    return dict(status, resolvedPath=path)


def remote_conflict():
    require_worktree()
    query = request["git"]
    path = query["path"]
    if not all(portable(part) for part in path.split("/")):
        fail("Unsupported conflict path.")
    if query["action"] == "RESOLVE":
        return resolve(query, path)
    if query["action"] != "CONFLICT":
        fail("Unexpected conflict request.")
    status, review, _, _ = read_conflict(path)
    return dict(status, conflict=review)


try:
    print(json.dumps({"resolved": root, "git": remote_conflict()}))
except UnicodeError:
    fail("Conflict resolution requires UTF-8 text.")
except (OSError, ValueError, KeyError, IndexError, subprocess.SubprocessError):
    fail("Cannot verify conflict resolution. Check the file and index on the host.")
