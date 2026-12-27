# Loaded after workspace_git_common.py. Mutations address only reviewed Git registrations.
stale = "Worktrees or branches changed. Refresh Worktrees and review again."
manual = "Check this worktree on the host."
max_trees = 64


def valid_path(path):
    return (path.startswith("/") and path != "/" and os.path.normpath(path) == path
            and not path.startswith("//") and not re.search(r"[\x00-\x1f\x7f-\x9f]", path))


def registrations():
    raw = history_output("worktree", "list", "--porcelain", "-z")
    records = raw.decode("utf-8").split("\0\0")
    if records.pop() or not 1 <= len(records) <= max_trees:
        fail("Worktrees requires Git with NUL-delimited listings and at most 64 worktrees.")
    rows = []
    for record in records:
        fields = {}
        for field in record.split("\0"):
            name, _, value = field.partition(" ")
            fields[name] = value
        path = fields["worktree"]
        if not valid_path(path) or "bare" in fields:
            fail("Use a non-bare repository with absolute worktree paths.")
        oid = fields.get("HEAD", "")
        if oid and not oid.strip("0"):
            oid = "(initial)"
        rows.append(dict(path=path, head=oid, ref=fields.get("branch", ""), locked="locked" in fields,
                         prunable="prunable" in fields, main=not rows))
    if len({row["path"] for row in rows}) != len(rows) or not any(row["path"] == root for row in rows):
        fail("The current folder is not a registered worktree.")
    return rows


def inspect(path, *args):
    with subprocess.Popen(command + ["-C", path, *args], env=git_env, stdin=subprocess.DEVNULL,
                          stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as process:
        raw = process.stdout.read(2 * limit + 1)
        if len(raw) > 2 * limit:
            process.kill()
            raise ValueError()
        if process.wait(timeout=12):
            raise ValueError()
        return raw


def check_index(path):
    # Omitted, assume-unchanged or submodule entries are not safe to remove.
    with subprocess.Popen(command + ["-C", path, "ls-files", "-v", "--stage", "-z"], env=git_env,
                          stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as process:
        tail = b""
        while True:
            block = process.stdout.read(65536)
            if not block:
                break
            parts = (tail + block).split(b"\0")
            tail = parts.pop()
            if len(tail) > limit or any(not item.startswith(b"H ") or item.startswith(b"H 160000") for item in parts):
                process.kill()
                return False
        return not tail and process.wait(timeout=12) == 0


def inspect_tree(row, common, paths):
    path = row["path"]
    row.update(available=False, changes=0, ignored=False, blocked=manual)
    if row["prunable"] or not os.path.isdir(path) or os.path.realpath(path) != path:
        return None
    marker = os.path.join(path, ".git")
    if os.path.islink(marker) or not (os.path.isdir(marker) if row["main"] else os.path.isfile(marker)):
        return None
    info = os.stat(path)
    details = inspect(path, "rev-parse", "--path-format=absolute", "--show-toplevel",
                      "--git-common-dir", "--absolute-git-dir").decode().splitlines()
    if len(details) != 3 or details[:2] != [path, common]:
        return None
    folder = details[2]
    if not row["main"]:
        if os.path.dirname(folder) != os.path.join(common, "worktrees") or os.path.realpath(folder) != folder:
            return None
        with open(os.path.join(folder, "gitdir"), "rb") as stream:
            link = os.fsdecode(stream.read(8192).rstrip(b"\n"))
        if os.path.realpath(os.path.join(folder, link)) != marker:
            return None
    raw = inspect(path, "status", "--porcelain=v1", "--no-renames", "-z", "--untracked-files=normal",
                  "--ignore-submodules=none", "--ignored=matching")
    entries = raw.split(b"\0")[:-1]
    row.update(available=True, changes=sum(not item.startswith(b"!! ") for item in entries),
               ignored=any(item.startswith(b"!! ") for item in entries))
    reason = ""
    if row["main"]:
        reason = "Main worktree"
    elif path == root:
        reason = "Current worktree"
    elif row["locked"]:
        reason = "Locked"
    elif not row["ref"] or row["head"] == "(initial)":
        reason = "No committed branch"
    elif entries:
        reason = "Contains changes or ignored files"
    elif any(other != path and os.path.commonpath([path, other]) in (path, other) for other in paths):
        reason = "Nested worktree"
    elif any(os.path.lexists(os.path.join(folder, name)) for name in
             ("MERGE_HEAD", "CHERRY_PICK_HEAD", "REVERT_HEAD", "rebase-apply", "rebase-merge",
              "sequencer", "BISECT_LOG", "index.lock", "HEAD.lock", "locked")):
        reason = "Git operation in progress"
    elif not check_index(path):
        reason = "Hidden index entries or submodules"
    row["blocked"] = reason
    return (info.st_dev, info.st_ino, folder)


def snapshot():
    rows = registrations()
    paths = [row["path"] for row in rows]
    common = os.fsdecode(git("rev-parse", "--path-format=absolute", "--git-common-dir").rstrip(b"\n"))
    identities = []
    for row in rows:
        try:
            identities.append(inspect_tree(row, common, paths))
        except (OSError, ValueError, subprocess.SubprocessError):
            row.update(available=False, changes=0, ignored=False, blocked=manual)
            identities.append(None)
    active = next(row for row in rows if row["path"] == root)
    if not active["available"] or (active["ref"], active["head"]) != current_head():
        fail("Cannot verify the current worktree. Check Git on the host.")
    branches = {}
    raw = history_output("for-each-ref", "--format=%(refname) %(objectname) %(symref)", "refs/heads/")
    for line in raw.decode().splitlines():
        ref, oid, symbolic = line.split(" ", 2)
        if not symbolic:
            branches[ref[11:]] = oid
    if len(branches) > 5000:
        fail("Worktrees supports up to 5,000 local branches.")
    stamp = json.dumps([root, common, identities, rows, branches], sort_keys=True).encode()
    return dict(current=root, entries=rows, branches=branches, token=hashlib.sha256(stamp).hexdigest())


def create(snapshot, query):
    primary = snapshot["entries"][0]
    path, branch = query["path"], query["branch"]
    if (not primary["available"] or not valid_path(path) or not portable(os.path.basename(path))
            or os.path.dirname(path) != os.path.dirname(primary["path"])
            or any(os.path.commonpath([path, row["path"]]) in (row["path"], path) for row in snapshot["entries"])
            or os.path.lexists(path)):
        fail("Choose an unused sibling folder beside the main worktree.")
    if not branch or branch.startswith("-") or git("check-ref-format", "--branch", branch) != (branch + "\n").encode():
        fail("Enter a valid local branch name.")
    tip = snapshot["branches"].get(branch)
    if tip:
        if query["start"] != tip or any(row["ref"] == "refs/heads/" + branch for row in snapshot["entries"]):
            fail(stale)
        args = ["add", "--", path, branch]
    else:
        if len(snapshot["branches"]) >= 5000:
            fail("Choose an existing branch. Worktrees supports up to 5,000 local branches.")
        if query["start"] != current_head()[1] or query["start"] == "(initial)":
            fail(stale)
        args = ["add", "--no-track", "-b", branch, "--", path, query["start"]]
    return args


def remote_worktrees():
    require_worktree()
    query = request["git"]
    action = query["action"]
    data = snapshot()
    if action != "WORKTREES":
        change = query["worktree"]
        if change["token"] != data["token"]:
            fail(stale)
        path = change["path"]
        if action == "ADD_WORKTREE":
            args = create(data, change)
        elif action == "REMOVE_WORKTREE":
            row = next((item for item in data["entries"] if item["path"] == path), None)
            if (not row or row["blocked"] or not row["available"] or row["ref"] != "refs/heads/" + change["branch"]
                    or row["head"] != change["start"] or data["branches"].get(change["branch"]) != row["head"]):
                fail("Only clean, unlocked linked worktrees on another branch can be removed.")
            args = ["remove", "--", path]
        else:
            fail("Unsupported worktree action.")
        # Let Git recheck occupancy, branch ownership and cleanliness. Never force, prune or delete a branch.
        if snapshot()["token"] != data["token"]:
            fail(stale)
        result = subprocess.run(["git", "-c", "submodule.recurse=false", "worktree", *args], env=git_env,
                                stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                                timeout=30)
        if result.returncode:
            fail("Git refused the worktree change. Check the branch, folder and Git hooks on the host.")
        data = snapshot()
        if action == "REMOVE_WORKTREE" and os.path.lexists(path):
            fail("The worktree folder remains on the host. Check it before retrying.")
    data["action"] = action
    current, head = current_head()
    return dict(branch=current[11:] if current else "(detached)", head=head, entries=[], worktrees=data)


try:
    print(json.dumps({"resolved": root, "git": remote_worktrees()}))
except (OSError, ValueError, KeyError, subprocess.SubprocessError):
    fail("Could not verify Git worktrees. Check Git and the registered folders on the host.")
