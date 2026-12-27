# Loaded after workspace_git_common.py. Select by full object ID, never by a stale reflog position.
import fcntl

git_env["GIT_NO_REPLACE_OBJECTS"] = "1"
stale = "Branch, changes or stash list changed. Reopen Stashes and review again."
options = ["--raw", "--no-abbrev", "--no-renames", "--no-ext-diff", "--no-textconv",
           "--ignore-submodules=none", "-z"]


def stack():
    current, head = current_head()
    raw = history_output("stash", "list", "--format=%H%x00%aI%x00%gs", "--no-show-signature", "--no-color", "-z")
    parts = raw.decode("utf-8", "replace").split("\0")
    if parts.pop() or len(parts) % 3 or len(parts) > 6000:
        fail("Cannot display this stash list. Manage large lists on the host.")
    entries = []
    for i in range(0, len(parts), 3):
        oid, date, subject = parts[i:i + 3]
        entries.append(dict(id=oid, date=date, subject=re.sub(r"[\x00-\x1f\x7f-\x9f]", " ", subject[:512])))
    token = hashlib.sha256(json.dumps([current, head]).encode() + raw).hexdigest()
    return current, head, entries, token


def check_operation():
    for name in ("MERGE_HEAD", "CHERRY_PICK_HEAD", "REVERT_HEAD", "rebase-apply", "rebase-merge", "sequencer"):
        if os.path.exists(git("rev-parse", "--git-path", name).rstrip(b"\n")):
            fail("Finish the Git operation in progress on the host first.")
    check_visible_index()


def changes(oid):
    if not oid:
        check_operation()
        yield "STAGED", history_output("diff", "--cached", "--ita-invisible-in-index", *options, "--")
        yield "WORKING", history_output("diff", "--ita-invisible-in-index", *options, "--")
        return
    parents = git("show", "-s", "--no-show-signature", "--no-notes", "--format=%P", oid, "--").decode().split()
    if len(parents) not in (2, 3):
        fail("Unsupported stash. Inspect it on the host.")
    base, index = parents[:2]
    args = ["diff-tree", "-r", "--no-commit-id", *options]
    yield "STAGED", history_output(*args, base, index, "--")
    yield "WORKING", history_output(*args, index, oid, "--")
    if len(parents) == 3:
        yield "UNTRACKED", history_output(*args, "--root", parents[2], "--")


def check_parents(path):
    parent = ""
    for name in path.split("/")[:-1]:
        parent = os.path.join(parent, name)
        if os.path.islink(parent) or (os.path.lexists(parent) and not os.path.isdir(parent)):
            fail("A file or link blocks the stash. Check the host.")


def check_filters(files):
    paths = b"".join(os.fsencode(path) + b"\0" for path in sorted({row["path"] for row in files}))
    attrs = git("check-attr", "-z", "--stdin", "filter", "working-tree-encoding", "ident", data=paths)
    if any(value not in (b"unspecified", b"unset") for value in attrs.split(b"\0")[2::3]):
        fail("Use Git on the host for changes with custom filters or encoding conversions.")


def inspect_stash(query, token):
    oid = query.get("id")
    digest = hashlib.sha256(token.encode())
    files, comparison = [], None
    for part, raw in changes(oid):
        digest.update(part.encode() + raw)
        parts = raw.split(b"\0")
        if parts.pop() or len(parts) % 2 or len(files) + len(parts) // 2 > 200:
            fail("Review up to 200 stash changes. Manage larger stashes on the host.")
        for i in range(0, len(parts), 2):
            old, new, left, right, code = parts[i][1:].decode("ascii").split()
            path = parts[i + 1].decode("utf-8", "surrogateescape")
            if (not all(portable(name) for name in path.split("/")) or code not in ("A", "D", "M")
                    or any(mode not in ("000000", "100644", "100755") for mode in (old, new))):
                fail("Excluded or unsupported stash changes. Use Git on the host.")
            files.append(dict(path=path, code=code, part=part))
            working = not oid and part == "WORKING"
            # A stash push resets deleted files and could replace an untracked ancestor.
            if not oid and code == "D":
                check_parents(path)
            if not oid and code == "D" and os.path.lexists(path):
                fail("Move the replacement file on the host before stashing a deletion.")
            if working and code == "A":
                fail("Finish staging intent-to-add files on the host first.")
            if working and new != "000000":
                folder, _, name = path.rpartition("/")
                with directory_fd(folder) as directory:
                    stamp = version(os.lstat(name, dir_fd=directory))
                    text = read(name, directory)
                    if text is None or stamp != version(os.lstat(name, dir_fd=directory)):
                        fail("Stash stable UTF-8 working files up to 1 MiB. Use Git on the host for other files.")
                digest.update(stamp.encode() + text.encode())
            if part == query.get("part") and path == query.get("path"):
                value = text if working and new != "000000" else blob(new, right)
                comparison = dict(path=path, oldMode=old, newMode=new, left=blob(old, left), right=value)
    if not files:
        fail("No tracked changes to stash." if not oid else "Empty stash. Use Git on the host.")
    if not oid:
        check_filters(files)
    if query.get("path") and not comparison:
        fail(stale)
    return dict(position=query.get("position"), files=files, comparison=comparison), digest.hexdigest()


def check_targets(files):
    check_operation()
    check_filters(files)
    if history_output("status", "--porcelain=v2", "--untracked-files=no", "--ignore-submodules=none", "-z"):
        fail("Stash or commit tracked changes before restoring a stash.")
    # Git may overwrite ignored files. Refuse collisions, including parent links and directories.
    paths = sorted({row["path"] for row in files})
    tracked = set(git("ls-files", "-z", "--", *paths).decode().split("\0"))
    for path in paths:
        check_parents(path)
        if os.path.lexists(path) and (path not in tracked or os.path.islink(path) or not os.path.isfile(path)):
            fail("Move conflicting files on the host before restoring this stash.")


def change_stash(action, query, point, review):
    current, head, entries, token = point
    if action in ("STASH_APPLY", "STASH_POP"):
        check_targets(review["files"])
    if stack() != point:
        fail(stale)
    if action == "STASH_CREATE":
        if len(entries) >= 2000:
            fail("Reduce the stash list on the host before creating a stash.")
        message = query.get("message", "")
        if len(message) > 128 or re.search(r"[\x00-\x1f\x7f-\x9f]", message):
            fail("Use a single-line stash message up to 128 characters.")
        args = ["--message", message] if message else []
        git("stash", "push", "--quiet", *args)
    else:
        if action in ("STASH_APPLY", "STASH_POP"):
            result = subprocess.run(command + ["stash", "apply", "--index", "--quiet", query["id"]],
                                    env=git_env, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                                    stderr=subprocess.DEVNULL, timeout=30)
            if result.returncode:
                fail("Could not fully apply the stash. Check for conflicts on the host. The stash was kept.")
        if action in ("STASH_DROP", "STASH_POP"):
            # Re-read the entire reflog after applying. Only Git may edit the reflog.
            if stack() != point:
                fail("Stash list changed. No stash was dropped. Check the host.")
            git("stash", "drop", "--quiet", "stash@{%d}" % query["position"])
    updated = stack()
    expected = list(entries)
    if action in ("STASH_DROP", "STASH_POP"):
        expected.pop(query["position"])
    if action == "STASH_CREATE" and updated[2]:
        expected.insert(0, updated[2][0])
    if updated[:2] != (current, head) or updated[2] != expected or (action == "STASH_CREATE" and updated[3] == token):
        fail("Stash result unconfirmed. Verify the list and changes on the host.")
    return updated


def remote_stash():
    action, query = request["git"]["action"], request["git"]["stash"]
    point = stack()
    current, head, entries, token = point
    review = None
    if action != "STASH_LIST":
        if head == "(initial)":
            fail("Create a commit on this branch first.")
        pos = query.get("position")
        if pos is not None:
            if not 0 <= pos < len(entries) or entries[pos]["id"] != query.get("id"):
                fail(stale)
        elif action not in ("STASH_REVIEW", "STASH_CREATE", "STASH_DIFF") or query.get("id"):
            fail(stale)
        review, fingerprint = inspect_stash(query, token)
        if query.get("token") != (token if action == "STASH_REVIEW" else fingerprint):
            fail(stale)
        if action in ("STASH_REVIEW", "STASH_DIFF"):
            token = fingerprint
        elif action in ("STASH_CREATE", "STASH_APPLY", "STASH_POP", "STASH_DROP"):
            if (pos is None) != (action == "STASH_CREATE"):
                fail(stale)
            current, head, entries, token = change_stash(action, query, point, review)
            review = None
        else:
            fail("Unsupported stash action.")
    data = dict(entries=entries, token=token, review=review, completed=action)
    return dict(branch=current[len("refs/heads/"):] if current else "(detached)", head=head, entries=[], stash=data)


try:
    require_worktree()
    # Worktrees share a stash. Serialize IDE writes across SSH sessions without leaving lock files behind.
    directory = os.open(git("rev-parse", "--git-common-dir").rstrip(b"\n"), os.O_RDONLY | os.O_DIRECTORY)
    try:
        if request["git"]["action"] not in ("STASH_LIST", "STASH_REVIEW", "STASH_DIFF"):
            fcntl.flock(directory, fcntl.LOCK_EX | fcntl.LOCK_NB)
        print(json.dumps({"resolved": root, "git": remote_stash()}))
    finally:
        os.close(directory)
except UnicodeError:
    fail("Stash comparisons require UTF-8 text.")
except (OSError, ValueError, KeyError, subprocess.SubprocessError):
    fail("Cannot complete the stash request. Check the repository on the host.")
