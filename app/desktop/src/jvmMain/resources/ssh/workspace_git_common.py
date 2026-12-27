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


def check_clean(current, head, operation):
    # Check all paths, including those omitted from the explorer and Git review.
    args = ["status", "--porcelain=v2", "-z", "--untracked-files=normal", "--ignore-submodules=none",
            "--no-renames", "--no-ahead-behind"]
    with subprocess.Popen(command + args, env=git_env, stdin=subprocess.DEVNULL,
                          stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as process:
        if process.stdout.read(1):
            process.kill()
            fail("Commit, stash or move all staged, modified and untracked files on the host before " + operation + ".")
        if process.wait(timeout=15):
            fail("Could not verify the remote working tree.")
    check_visible_index()
    if not current and not git("for-each-ref", "--count=1", "--contains=" + head, "refs/heads/"):
        fail("Create a local branch to keep this detached commit before switching.")


def check_visible_index():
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


def require_worktree():
    if root != request.get("resolved"):
        fail("The remote directory moved. Reopen the workspace.")
    if not shutil.which("git"):
        fail("Git is unavailable on the SSH host.")
    if (not os.path.exists(".git") or os.path.islink(".git")
            or git("rev-parse", "--show-toplevel") != os.fsencode(root) + b"\n"):
        fail("Open the top-level folder of a Git working tree.")


def blob(mode, oid):
    if mode == "000000":
        return ""
    if int(git("cat-file", "-s", oid)) > limit:
        fail("Git comparison supports files up to 1 MiB.")
    data = git("cat-file", "blob", oid)
    if b"\0" in data:
        fail("Git comparison requires UTF-8 text.")
    return data.decode("utf-8")
