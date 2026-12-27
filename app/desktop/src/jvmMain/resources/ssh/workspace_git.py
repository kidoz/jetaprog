# Loaded after the shared SSH path, size and file helpers in workspace.py.
git_env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
git_env.update(GIT_OPTIONAL_LOCKS="0", GIT_TERMINAL_PROMPT="0", GIT_NO_LAZY_FETCH="1",
               GIT_LITERAL_PATHSPECS="1", LC_ALL="C")
command = ["git", "-c", "core.fsmonitor=false", "-c", "core.hooksPath=/dev/null",
           "-c", "maintenance.auto=false", "-c", "gc.auto=0"]


def git(*args, data=b""):
    result = subprocess.run(command + list(args), env=git_env, input=data, stdout=subprocess.PIPE,
                            stderr=subprocess.DEVNULL, timeout=15)
    if result.returncode:
        fail("Git could not complete the request. Check the repository and index, then refresh.")
    return result.stdout


def changes():
    # Porcelain v2 is NUL-delimited, including for names with spaces and non-ASCII characters.
    args = ["status", "--porcelain=v2", "-z", "--branch", "--no-ahead-behind",
            "--untracked-files=all", "--no-renames", "--ignore-submodules=all"]
    with subprocess.Popen(command + args, env=git_env, stdin=subprocess.DEVNULL,
                          stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as process:
        raw = process.stdout.read(2 * limit + 1)
        if len(raw) > 2 * limit:
            process.kill()
            fail("Too many Git changes. Reduce the number of untracked files.")
        if process.wait(timeout=15):
            fail("Cannot read Git status. Check the repository and permissions.")
    info = {}
    rows = {}
    skipped = 0
    for line in raw.split(b"\0"):
        if not line:
            continue
        if line.startswith(b"# "):
            key, _, value = line[2:].partition(b" ")
            info[key] = value.decode("utf-8", "replace")
            continue
        if line.startswith(b"? "):
            path = line[2:]
            codes = ".?"
            fields = []
        elif line.startswith(b"1 ") or line.startswith(b"u "):
            fields = line.split(b" ", 10 if line.startswith(b"u ") else 8)
            path = fields.pop()
            codes = "UU" if fields[0] == b"u" else fields[1].decode("ascii")
        else:
            fail("Unrecognized Git status. Refresh the repository.")
        path = path.decode("utf-8", "surrogateescape")
        if not all(portable(part) for part in path.split("/")):
            skipped += 1
            continue
        if fields and fields[0] == b"1" and any(m not in (b"000000", b"100644", b"100755") for m in fields[3:6]):
            skipped += 1
            continue
        # A staged deletion with a newly recreated file has a second, untracked record.
        if path in rows:
            if codes == ".?":
                codes = rows[path][0][0] + "?"
                fields = rows[path][1]
            else:
                codes = codes[0] + "?"
        rows[path] = (codes, fields)
    head = info[b"branch.oid"]
    branch = info[b"branch.head"]
    public = [{"path": p, "codes": row[0]} for p, row in list(rows.items())[:200]]
    return dict(branch=branch, head=head, entries=public, skipped=skipped, limited=len(rows) > 200), rows


def blob(mode, oid):
    if mode == "000000":
        return ""
    if int(git("cat-file", "-s", oid)) > limit:
        fail("Git comparison supports files up to 1 MiB.")
    data = git("cat-file", "blob", oid)
    if b"\0" in data:
        fail("Git comparison requires UTF-8 text.")
    return data.decode("utf-8")


def review(query, summary, rows):
    path = query["path"]
    staged = query.get("staged", False)
    codes, fields = rows.get(path, ("..", []))
    if codes[0 if staged else 1] not in "AMD?" or codes == "UU":
        fail("Git status changed. Refresh and review the file again.")
    if fields:
        head_mode, index_mode, work_mode, head_id, index_id = [f.decode("ascii") for f in fields[3:8]]
    else:
        head_mode = index_mode = work_mode = "000000"
        head_id = index_id = "0" * (64 if len(summary["head"]) == 64 else 40)
    indexed = blob(index_mode, index_id)
    stamp = ""
    if staged:
        left, right = blob(head_mode, head_id), indexed
        old, new = head_mode, index_mode
    else:
        left, right = indexed, ""
        old, new = index_mode, "000000"
        if codes[1] != "D":
            folder, _, name = path.rpartition("/")
            with directory_fd(folder) as directory:
                info = os.lstat(name, dir_fd=directory)
                stamp = version(info)
                right = read(name, directory)
                if right is None or stamp != version(os.lstat(name, dir_fd=directory)):
                    fail("Review a stable, regular UTF-8 file up to 1 MiB.")
                new = work_mode if codes[1] != "?" else ("100755" if info.st_mode & 0o100 else "100644")
        if new != "000000" and git("check-attr", "-z", "filter", "--", path).split(b"\0")[2] not in (b"unspecified", b"unset"):
            fail("Use Git on the host for files with custom filters.")
    fingerprint = [summary["branch"], summary["head"], path, codes, staged, old, new,
                   head_id, index_id, stamp, left, right]
    token = hashlib.sha256(json.dumps(fingerprint).encode()).hexdigest()
    diff = dict(path=path, staged=staged, left=left, right=right, oldMode=old, newMode=new, token=token)
    return diff, head_id, index_mode, index_id


def index_entry(path, mode, oid):
    if mode == "000000":
        return b""
    return (mode + " " + oid + " 0\t" + path + "\0").encode("utf-8")


def apply_review(query, summary, rows):
    diff, head_id, index_mode, index_id = review(query, summary, rows)
    if diff["token"] != query["token"]:
        fail("The branch, index or file changed. Refresh and review again.")
    path = diff["path"]
    mode = diff["oldMode"] if diff["staged"] else diff["newMode"]
    if mode == "000000":
        oid = "0" * len(head_id)
    elif diff["staged"]:
        oid = head_id
    else:
        data = diff["right"].encode("utf-8")
        oid = git("hash-object", "-w", "--path=" + path, "--stdin", data=data).strip().decode("ascii")
        if blob(mode, oid) != diff["right"]:
            fail("Git would transform the reviewed text. Stage this file on the host.")
    if git("ls-files", "--stage", "-z", "--", path) != index_entry(path, index_mode, index_id):
        fail("The index changed or the path overlaps other files. Refresh Git status.")
    # One literal index record. No recursive add, checkout, reset of other paths or working tree write.
    record = (mode + " " + oid + "\t" + path + "\0").encode("utf-8")
    git("update-index", "-z", "--index-info", data=record)
    actual = git("ls-files", "--stage", "-z", "--", path)
    if actual != index_entry(path, mode, oid):
        fail("Index change unconfirmed. Refresh Git status before retrying.")


def history_output(*args):
    with subprocess.Popen(command + list(args), env=git_env, stdin=subprocess.DEVNULL,
                          stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as process:
        raw = process.stdout.read(2 * limit + 1)
        if len(raw) > 2 * limit:
            process.kill()
            fail("Git history output exceeds 2 MiB. Narrow the history filters.")
        if process.wait(timeout=15):
            fail("Cannot read the revision. Refresh Git history.")
    return raw


def history_commit(value, head):
    if not re.fullmatch(r"[a-f0-9]{40}|[a-f0-9]{64}", value) or len(value) != len(head):
        fail("Invalid commit identifier.")
    git("merge-base", "--is-ancestor", value, head)


def history_log(query, head):
    if head == "(initial)":
        return {"commits": []}
    args = ["log", "--no-show-signature", "--no-notes", "--no-decorate", "--encoding=UTF-8",
            "--format=%H%x00%an%x00%aI%x00%s", "-z", "--max-count=21",
            "--skip=" + str(query.get("offset", 0)), "--fixed-strings", "--regexp-ignore-case"]
    for field, option in (("author", "--author="), ("message", "--grep=")):
        value = query.get(field, "")
        if value:
            args.append(option + value)
    line = query.get("line", 0)
    if line:
        if not query.get("path") or not 1 <= line <= limit:
            fail("Invalid line history request.")
        args.extend(["--no-patch", "--no-textconv", "-L", str(line) + "," + str(line) + ":" + query["path"]])
    args.extend([head, "--"])
    if query.get("path") and not line:
        args.append(query["path"])
    raw = history_output(*args)
    parts = raw.decode("utf-8", "replace").split("\0")
    if parts.pop() or len(parts) % 4:
        fail("Unexpected Git log format.")
    commits = []
    for i in range(0, min(len(parts), 80), 4):
        oid, author, date, subject = parts[i:i + 4]
        commits.append(dict(id=oid, author=author[:256], date=date, subject=subject[:512]))
    return dict(commits=commits, more=len(parts) > 80)


def history_detail(query, head):
    revision = query["revision"]
    history_commit(revision, head)
    base = query.get("base", "")
    if base:
        history_commit(base, head)
    metadata = history_output("show", "-s", "--no-show-signature", "--no-notes", "--no-decorate",
                              "--format=%P%x00%B", "--encoding=UTF-8", revision, "--")
    parents, _, message = metadata.decode("utf-8", "replace").partition("\0")
    parent = base or parents.partition(" ")[0]
    revisions = [parent, revision] if parent else ["--root", revision]
    paths = [query["path"]] if query.get("path") else []
    raw = history_output("diff-tree", "-r", "--raw", "--no-commit-id", "--no-abbrev", "--no-ext-diff",
                         "--no-renames", "--no-textconv", "-z", *revisions, "--", *paths)
    parts = raw.split(b"\0")
    if parts.pop() or len(parts) % 2:
        fail("Unexpected revision changes.")
    files = []
    skipped = 0
    limited = False
    for i in range(0, len(parts), 2):
        old, new, left, right, code = parts[i][1:].decode("ascii").split()
        path = parts[i + 1].decode("utf-8", "surrogateescape")
        if paths and path != paths[0]:
            continue
        if (not all(portable(part) for part in path.split("/")) or code not in ("A", "D", "M")
                or any(mode not in ("000000", "100644", "100755") for mode in (old, new))):
            skipped += 1
            continue
        if query.get("file") == path:
            return dict(comparison=dict(path=path, oldMode=old, newMode=new,
                                        left=blob(old, left), right=blob(new, right)))
        if len(files) == 200:
            limited = True
            continue
        files.append(dict(path=path, code=code))
    if query.get("file"):
        fail("This path is unavailable in the selected comparison.")
    message = message.rstrip("\n")
    if len(message) > 8192:
        message = message[:8191] + "…"
    return dict(detail=dict(revision=revision, parent=parent, message=message, files=files,
                            limited=limited, skipped=skipped))


def blame_page(query, head):
    import datetime

    path = query["path"]
    start = query.get("offset", 0)
    if not path or start < 0 or start % 100 or start >= limit:
        fail("Invalid blame range.")
    if head == "(initial)":
        fail("No commits yet. Blame requires a committed file.")
    entry = history_output("ls-tree", "-z", head, "--", path)
    info, _, name = entry.partition(b"\t")
    if name != path.encode("utf-8") + b"\0":
        fail("This path is not tracked at HEAD.")
    mode, kind, oid = info.decode("ascii").split()
    if mode not in ("100644", "100755") or kind != "blob":
        fail("Blame requires a regular text file at HEAD.")
    text = blob(mode, oid)
    total = text.count("\n") + int(bool(text) and not text.endswith("\n"))
    if start and start >= total:
        fail("Line range changed. Refresh blame.")
    end = min(start + 100, total)
    rows = []
    if total:
        raw = history_output("blame", "--line-porcelain", "--encoding=UTF-8", "--no-textconv",
                             "-L", str(start + 1) + "," + str(end), head, "--", path)
        fields = {}
        for record in raw.split(b"\n"):
            if record.startswith(b"\t"):
                stamp = datetime.datetime.fromtimestamp(int(fields["author-time"]), datetime.timezone.utc)
                zone = datetime.datetime.strptime(fields["author-tz"], "%z").tzinfo
                commit = dict(id=revision, author=fields["author"][:256],
                              date=stamp.astimezone(zone).isoformat(), subject=fields.get("summary", "")[:512])
                rows.append(dict(commit=commit, text=record[1:].rstrip(b"\r").decode("utf-8")))
                fields = {}
            elif record:
                key, _, value = record.partition(b" ")
                if not fields:
                    revision = key.decode("ascii")
                    if int(value.split()[1]) != start + len(rows) + 1:
                        fail("Unexpected Git blame line number.")
                fields[key.decode("ascii")] = value.decode("utf-8", "replace")
    if len(rows) != end - start:
        fail("Unexpected Git blame range.")
    return dict(blame=dict(total=total, offset=start, rows=rows,
                           digest=hashlib.sha256(text.encode("utf-8")).hexdigest()))


def current_head():
    ref = subprocess.run(command + ["symbolic-ref", "-q", "HEAD"], env=git_env,
                         stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=15)
    current = ref.stdout.decode("utf-8").strip()
    tip = subprocess.run(command + ["rev-parse", "--verify", "--quiet", "HEAD"], env=git_env,
                         stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=15)
    if ref.returncode not in (0, 1) or tip.returncode not in (0, 1) or (tip.returncode and ref.returncode):
        fail("Cannot read the current Git revision.")
    head = tip.stdout.decode("ascii").strip() or "(initial)"
    return current, head


def history(query):
    for name in ("path", "file"):
        if query.get(name) and not all(portable(part) for part in query[name].split("/")):
            fail("Invalid history path.")
    current, head = current_head()
    branch = current[len("refs/heads/"):] if current else "(detached)"
    if query.get("anchor") and query["anchor"] != head:
        fail("HEAD changed. Refresh the history or blame view.")
    if query.get("blame"):
        result = blame_page(query, head)
    else:
        result = history_detail(query, head) if query.get("revision") else history_log(query, head)
    return dict(branch=branch, head=head, entries=[], history=result)


def branch_list():
    current, head = current_head()
    fmt = ("%(refname)%00%(objectname)%00%(upstream)%00%(upstream:track,nobracket)%00"
           "%(if)%(worktreepath)%(then)busy%(end)%00%(symref)")
    args = ["for-each-ref", "--sort=refname", "--format=" + fmt, "refs/heads/", "refs/remotes/"]
    with subprocess.Popen(command + args, env=git_env, stdin=subprocess.DEVNULL,
                          stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as process:
        raw = process.stdout.read(2 * limit + 1)
        if len(raw) > 2 * limit:
            process.kill()
            fail("Branch metadata exceeds 2 MiB.")
        if process.wait(timeout=15):
            fail("Cannot list branches. Check Git on the host.")
    refs = []
    for line in raw.decode("utf-8").split("\n"):
        if not line:
            continue
        name, oid, upstream, tracking, busy, symbolic = line.split("\0")
        if not symbolic:
            refs.append(dict(ref=name, oid=oid, upstream=upstream, tracking=tracking, busy=bool(busy)))
    if (current, head) != current_head():
        fail("HEAD changed. Refresh branches.")
    branch = current[len("refs/heads/"):] if current else "(detached)"
    return dict(branch=branch, head=head, entries=[], branches=dict(current=current, refs=refs))


def check_switch(current, head):
    # Check all paths, including those omitted from the explorer and Git review.
    args = ["status", "--porcelain=v2", "-z", "--untracked-files=normal", "--ignore-submodules=none",
            "--no-renames", "--no-ahead-behind"]
    with subprocess.Popen(command + args, env=git_env, stdin=subprocess.DEVNULL,
                          stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as process:
        if process.stdout.read(1):
            process.kill()
            fail("Commit, stash or move all staged, modified and untracked files on the host before switching.")
        if process.wait(timeout=15):
            fail("Could not verify the remote working tree.")
    with subprocess.Popen(command + ["ls-files", "-v", "-z"], env=git_env, stdin=subprocess.DEVNULL,
                          stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as process:
        start = True
        while True:
            block = process.stdout.read(65536)
            if not block:
                break
            if (start and block[0:1] != b"H") or re.search(rb"\0[^H]", block):
                process.kill()
                fail("The index has hidden or unmerged entries. Check the working tree on the host.")
            start = block.endswith(b"\0")
        if process.wait(timeout=15):
            fail("Could not verify the remote index.")
    if not current and not git("for-each-ref", "--count=1", "--contains=" + head, "refs/heads/"):
        fail("Create a local branch to keep this detached commit before switching.")


def branches(query):
    snapshot = branch_list()
    action = query["action"]
    if action == "BRANCHES":
        return snapshot
    change = query["branchChange"]
    current = snapshot["branches"]["current"]
    head = snapshot["head"]
    if head == "(initial)" or current != change["current"] or head != change["head"]:
        fail("HEAD changed. Refresh branches.")
    refs = {item["ref"]: item for item in snapshot["branches"]["refs"]}
    name = change["name"]
    local = "refs/heads/" + name
    source = change["source"]
    oid = change["oid"]
    if (not name or name.startswith("-") or name in ("HEAD", "@") or "@{" in name or "\0" in name
            or git("check-ref-format", "--branch", name) != name.encode("utf-8") + b"\n"):
        fail("Invalid Git branch name.")
    if source and (source not in refs or refs[source]["oid"] != oid):
        fail("The selected branch changed. Refresh branches.")
    if action == "SWITCH_BRANCH":
        if source != local or local == current or refs[local]["busy"]:
            fail("This branch is already checked out in a working tree.")
        check_switch(current, head)
        if current_head() != (current, head) or git("rev-parse", "--verify", local).strip().decode("ascii") != oid:
            fail("The branch changed. Refresh branches.")
        args = ["switch", "--no-guess", "--no-overwrite-ignore", "--no-recurse-submodules", "--", name]
    elif action == "CREATE_BRANCH":
        if local in refs:
            fail("This local branch already exists.")
        if source:
            if not source.startswith("refs/remotes/"):
                fail("Choose a remote-tracking branch.")
            args = ["branch", "--track", "--", name, source]
        else:
            if oid != head:
                fail("The source commit changed. Refresh branches.")
            args = ["branch", "--no-track", "--", name, head]
    else:
        fail("Unsupported branch action.")
    result = subprocess.run(command + args, env=git_env, stdin=subprocess.DEVNULL,
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=15)
    if result.returncode:
        fail("Git refused the branch operation. Check names, file conflicts and other worktrees on the host.")
    updated = branch_list()
    expected = local if action == "SWITCH_BRANCH" else current
    row = next((item for item in updated["branches"]["refs"] if item["ref"] == local), None)
    if (updated["branches"]["current"] != expected or not row or row["oid"] != oid
            or (action == "CREATE_BRANCH" and row["upstream"] != source)):
        fail("Branch change unconfirmed. Refresh branches.")
    updated["branches"]["completed"] = action
    return updated


def remote_git():
    if root != request.get("resolved"):
        fail("The remote directory moved. Reopen the workspace.")
    if not shutil.which("git"):
        fail("Git is unavailable on the SSH host.")
    if (not os.path.exists(".git") or os.path.islink(".git")
            or git("rev-parse", "--show-toplevel") != os.fsencode(root) + b"\n"):
        fail("Open the top-level folder of a Git working tree.")
    query = request["git"]
    if query["action"] in ("BRANCHES", "SWITCH_BRANCH", "CREATE_BRANCH"):
        return branches(query)
    if query["action"] == "HISTORY":
        return history(query["history"])
    summary, rows = changes()
    if query["action"] == "REVIEW":
        summary["diff"] = review(query, summary, rows)[0]
    elif query["action"] == "APPLY":
        apply_review(query, summary, rows)
        summary = changes()[0]
        summary["applied"] = True
    elif query["action"] != "STATUS":
        fail("Unsupported Git operation.")
    return summary


try:
    print(json.dumps({"resolved": root, "git": remote_git()}))
except UnicodeError:
    fail("Git comparison requires UTF-8 text.")
except (OSError, ValueError, KeyError, IndexError, OverflowError, subprocess.SubprocessError):
    fail("Git operation failed. Refresh the repository and check the file.")
