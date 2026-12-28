# Loaded after workspace_revision.py. All revisions used for writes are full object IDs.
git_env.update(GIT_EDITOR="true", GIT_SEQUENCE_EDITOR="true", GIT_MERGE_AUTOEDIT="no")


def preview_env(scratch):
    objects = os.fsdecode(git("rev-parse", "--git-path", "objects").rstrip(b"\n"))
    return dict(git_env, GIT_OBJECT_DIRECTORY=scratch, GIT_ALTERNATE_OBJECT_DIRECTORIES=os.path.abspath(objects),
                GIT_AUTHOR_NAME="Preview", GIT_COMMITTER_NAME="Preview",
                GIT_AUTHOR_EMAIL="preview@example.invalid", GIT_COMMITTER_EMAIL="preview@example.invalid")


def trial_tree(env, head, oid):
    with subprocess.Popen(command + ["merge-tree", "--write-tree", "--name-only", "-z", head, oid],
                          env=env, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                          stderr=subprocess.DEVNULL) as process:
        raw = process.stdout.read(limit + 1)
        if len(raw) > limit:
            process.kill()
            return None, None
        code = process.wait(timeout=15)
    tree = raw.partition(b"\0")[0].decode("ascii", "replace")
    if not valid_id(tree):
        return None, None
    if code == 0:
        return tree, []
    if code == 1 and b"\0\0" in raw:
        paths = raw.split(b"\0\0", 1)[0].split(b"\0")[1:]
        if paths:
            return None, paths
    return None, None


def predict_merge(head, oid):
    with tempfile.TemporaryDirectory() as scratch:
        _, paths = trial_tree(preview_env(scratch), head, oid)
        return None if paths is None else len(paths)


def trial_step(env, head, oid, last):
    def ancestor(left, right):
        result = subprocess.run(command + ["merge-base", "--is-ancestor", left, right], env=env,
                                stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                                stderr=subprocess.DEVNULL, timeout=15)
        if result.returncode not in (0, 1):
            fail(stale)
        return result.returncode == 0

    if ancestor(oid, head):
        return head, dict(kind="INCLUDED")
    if ancestor(head, oid):
        return oid, dict(kind="FAST_FORWARD")
    tree, conflicts = trial_tree(env, head, oid)
    if conflicts is None:
        return None, dict(kind="UNAVAILABLE")
    if conflicts:
        paths = [path.decode("utf-8", "surrogateescape") for path in conflicts[:20]]
        visible = [path for path in paths if all(portable(part) for part in path.split("/"))]
        return None, dict(kind="CONFLICT", conflicts=len(conflicts), paths=visible)
    if last:
        return None, dict(kind="MERGE")
    # Give the next merge both parents without touching a ref, the index or the repository's objects.
    result = subprocess.run(command + ["commit-tree", tree, "-p", head, "-p", oid, "-m", "Preview"],
                            env=env, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                            stderr=subprocess.DEVNULL, timeout=15)
    tip = result.stdout.decode("ascii").strip()
    if result.returncode or not valid_id(tip):
        return None, dict(kind="UNAVAILABLE")
    return tip, dict(kind="MERGE")


def forecast(order, point):
    if not 1 <= len(order) <= 3 or order[0] != point or len({p["ref"] for p in order}) != len(order):
        fail(stale)
    for source in order:
        if not source["ref"].startswith("refs/heads/"):
            fail(stale)
        verify_point(source)
    check_clean(point["current"], point["head"], "planning merges")
    head = point["head"]
    steps = []
    with tempfile.TemporaryDirectory() as scratch:
        env = preview_env(scratch)
        for index, source in enumerate(order):
            if head is None:
                steps.append(dict(kind="WAITING"))
                continue
            head, step = trial_step(env, head, source["oid"], index == len(order) - 1)
            steps.append(step)
    for source in order:
        verify_point(source)
    return steps


def compare(point):
    verify_point(point)
    head, oid = point["head"], point["oid"]
    base = git("merge-base", head, oid).decode().strip()
    ahead, behind = map(int, git("rev-list", "--left-right", "--count", head + "..." + oid).split())
    merges = bool(git("rev-list", "--merges", "-1", oid + ".." + head))
    result = dict(target=point, base=base, ahead=ahead, behind=behind, merges=merges,
                  incoming=history_log({}, head + ".." + oid)["commits"],
                  outgoing=history_log({}, oid + ".." + head)["commits"])
    if ahead and behind:
        result["predictedConflicts"] = predict_merge(head, oid)
    verify_point(point)
    return result


def metadata(folder, name):
    path = os.path.join(folder, name)
    if not os.path.lexists(path):
        return b""
    if not stat.S_ISREG(os.lstat(path).st_mode) or os.path.getsize(path) > limit:
        fail(manual)
    with open(path, "rb") as stream:
        return stream.read(limit + 1)


def active_operation(folder, current, head):
    def exists(name):
        return os.path.lexists(os.path.join(folder, name))

    if any(exists(name) for name in ("rebase-apply", "sequencer",
                                     "MERGE_AUTOSTASH", "rebase-merge/autostash", "rebase-merge/update-refs")):
        fail(manual)
    replay = [op for op in ("CHERRY_PICK", "REVERT") if exists(op + "_HEAD")]
    if replay:
        if len(replay) != 1 or exists("MERGE_HEAD") or exists("rebase-merge") or not current.startswith("refs/heads/"):
            fail(manual)
        operation = replay[0]
        raw = [metadata(folder, name) for name in (operation + "_HEAD", "MERGE_MSG", "AUTO_MERGE")]
        original, onto = head, raw[0].decode().strip()
    elif exists("rebase-merge"):
        if current or exists("MERGE_HEAD") or os.path.islink(os.path.join(folder, "rebase-merge")):
            fail(manual)
        operation = "REBASE"
        fields = ("head-name", "orig-head", "onto", "done", "git-rebase-todo", "stopped-sha", "message", "author-script")
        raw = [metadata(folder, "rebase-merge/" + name) for name in fields]
        current, original, onto = (value.decode().strip() for value in raw[:3])
        if not current.startswith("refs/heads/") or not raw[3]:
            fail(manual)
        for line in (raw[3] + b"\n" + raw[4]).splitlines():
            if line.strip() and not line.startswith((b"pick ", b"#")):
                fail(manual)
        verify_ref(current, original)
    elif exists("MERGE_HEAD"):
        operation = "MERGE"
        raw = [metadata(folder, name) for name in ("MERGE_HEAD", "MERGE_MSG", "MERGE_MODE", "ORIG_HEAD")]
        original, onto = head, raw[0].decode().strip()
        if not current.startswith("refs/heads/") or raw[3].decode().strip() != head:
            fail(manual)
    else:
        return None, ""
    if not valid_id(onto):
        fail(manual)
    # Bind approval to the actual index (including unmerged stages), messages and working conflict files.
    status = history_output("status", "--porcelain=v1", "--no-renames", "-z", "--untracked-files=normal",
                            "--ignore-submodules=none")
    stamp = hashlib.sha256(status)
    for data in raw:
        stamp.update(hashlib.sha256(data).digest())
    with subprocess.Popen(command + ["ls-files", "-v", "--stage", "-z"], env=git_env, stdin=subprocess.DEVNULL,
                          stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as process:
        start = True
        while True:
            block = process.stdout.read(65536)
            if not block:
                break
            if (start and block[0:1] not in (b"H", b"M")) or re.search(rb"\0[^HM]", block):
                process.kill()
                fail("Check hidden index entries on the host.")
            stamp.update(block)
            start = block.endswith(b"\0")
        if process.wait(timeout=15):
            fail("Could not verify the remote index.")
    conflicts = staged = 0
    blocked = False
    for row in status.split(b"\0"):
        if not row:
            continue
        if row[:2] in (b"DD", b"AU", b"UD", b"UA", b"DU", b"AA", b"UU"):
            conflicts += 1
            if os.path.lexists(row[3:]):
                info = os.lstat(row[3:])
                stamp.update(str((info.st_mode, info.st_size, info.st_mtime_ns, info.st_ctime_ns)).encode())
                if stat.S_ISREG(info.st_mode):
                    with open(row[3:], "rb") as file:
                        stamp.update(hashlib.sha256(file.read(limit + 1)).digest())
        else:
            staged += int(row[:1] not in (b" ", b"?"))
            blocked |= row[1:2] != b" "
    paused = dict(operation=operation, current=current, original=original, onto=onto,
                  conflicts=conflicts, staged=staged, blocked=blocked)
    return paused, digest([paused, head, stamp.hexdigest()])


def protect_ignored(*revisions):
    # Rebase and abort can reset files without merge's --no-overwrite-ignore safeguard.
    ignored = history_output("ls-files", "--others", "--ignored", "--exclude-standard", "-z")
    if not ignored:
        return
    paths = set(ignored.rstrip(b"\0").split(b"\0"))
    folders = set()
    for path in paths:
        while b"/" in path:
            path = path.rsplit(b"/", 1)[0]
            folders.add(path)
    for revision in set(revisions):
        tracked = history_output("ls-tree", "-r", "--name-only", "-z", revision)
        for path in tracked.split(b"\0"):
            if path in folders:
                fail("Move ignored files that overlap the checkout before continuing.")
            while path:
                if path in paths:
                    fail("Move ignored files that overlap the checkout before continuing.")
                path = path.rpartition(b"/")[0]


def start_args(action, point, comparison):
    if not comparison["behind"]:
        fail("The current branch is already up to date.")
    if action == "MERGE":
        return ["-c", "branch." + point["current"][11:] + ".mergeOptions=", "merge", "--no-edit",
                "--no-autostash", "--no-overwrite-ignore", "--no-squash", "--no-stat", "--ff",
                "-m", "Merge " + point["ref"] + " into " + point["current"][11:], point["oid"]]
    if comparison["merges"] or not comparison["ahead"]:
        fail("Only divergent, linear branches can be rebased here.")
    return ["rebase", "--merge", "--no-autostash", "--no-fork-point", "--no-rebase-merges", point["oid"]]


def integrate(query, folder, current, head, paused, token):
    action = query["action"]
    point = query.get("target")
    plan = query.get("replay")
    if action in ("CHERRY_PICK", "REVERT") and plan and not point and not paused:
        source = plan.get("source")
        if (bool(source) != (action == "CHERRY_PICK") or (current, head) != (plan["current"], plan["head"])
                or not current.startswith("refs/heads/")):
            fail(stale)
        revision = plan["revision"]
        detail = history_detail(dict(revision=revision, source=source), head)["detail"]
        if detail.get("replay") != dict(plan, source=source):
            fail(stale)
        check_clean(current, head, "applying a commit")
        protect_ignored((detail["parent"] or head) if action == "REVERT" else revision)
        if source:
            verify_point(source)
        if current_head() != (current, head) or active_operation(folder, current, head)[0]:
            fail(stale)
        operation, branch, original, onto = action, current, head, revision
        args = [action.lower().replace("_", "-"), "--no-edit", revision]
    elif action in ("MERGE", "REBASE") and point and not paused and not plan:
        comparison = compare(point)
        if query.get("token") != digest(comparison):
            fail(stale)
        args = start_args(action, point, comparison)
        check_clean(current, head, "integrating branches")
        protect_ignored(point["oid"])
        verify_point(point)
        if active_operation(folder, current, head)[0]:
            fail(stale)
        operation, branch, original, onto = action, current, head, point["oid"]
    elif action in ("CONTINUE_INTEGRATION", "ABORT_INTEGRATION") and not point and not plan and paused:
        if token != query.get("token") or paused["blocked"]:
            fail(stale)
        abort = action == "ABORT_INTEGRATION"
        if not abort and paused["conflicts"]:
            fail("Resolve and stage all conflicts before continuing.")
        operation, branch = paused["operation"], paused["current"]
        original, onto = paused["original"], paused["onto"]
        if not abort and operation in ("CHERRY_PICK", "REVERT") and not paused["staged"]:
            fail("No changes to commit. Abort or finish this operation on the host.")
        protect_ignored(original, onto)
        if current_head() != (current, head) or active_operation(folder, current, head)[1] != token:
            fail(stale)
        args = [operation.lower().replace("_", "-"), "--abort" if abort else "--continue"]
    else:
        fail(stale)

    # Writes use the trusted host's Git hooks, identity and signing policy.
    options = ["git", "-c", "user.useConfigOnly=true", "-c", "rebase.updateRefs=false",
               "-c", "rerere.enabled=false", "-c", "submodule.recurse=false"]
    result = subprocess.run(options + args, env=git_env, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                            stderr=subprocess.DEVNULL, timeout=30)
    current, head = current_head()
    next_op, token = active_operation(folder, current, head)
    if next_op:
        if (action == "ABORT_INTEGRATION" or next_op["operation"] != operation or next_op["current"] != branch
                or next_op["original"] != original or next_op["onto"] != onto or
                (result.returncode and not next_op["conflicts"] and
                 (operation not in ("CHERRY_PICK", "REVERT") or next_op["staged"]))):
            fail("Git stopped. Check hooks, signing and the operation on the host.")
    else:
        if result.returncode or current != branch:
            fail("Git could not finish. Check hooks, signing and the working tree on the host.")
        if action == "ABORT_INTEGRATION":
            if head != original:
                fail(stale)
        elif operation in ("CHERRY_PICK", "REVERT"):
            if head == original or git("show", "-s", "--no-show-signature", "--format=%P", head).decode().strip() != original:
                fail("Commit result unconfirmed. Verify Git history on the host.")
        else:
            git("merge-base", "--is-ancestor", onto, head)
            if operation == "MERGE":
                git("merge-base", "--is-ancestor", original, head)
    return current, head, next_op, token


def remote_integration():
    require_worktree()
    query = request["git"]
    current, head = current_head()
    if not valid_id(head):
        fail("Make a first commit on the host before integrating branches.")
    folder = os.fsdecode(git("rev-parse", "--absolute-git-dir").rstrip(b"\n"))
    paused, token = active_operation(folder, current, head)
    comparison = None
    steps = []
    order = query.get("order", [])
    if order and (query["action"] != "INTEGRATION" or not query.get("target")):
        fail(stale)
    if query["action"] != "INTEGRATION":
        current, head, paused, token = integrate(query, folder, current, head, paused, token)
    elif query.get("target"):
        if paused:
            fail("Open Merge / rebase to finish the operation in progress.")
        comparison = compare(query["target"])
        token = digest(comparison)
        if order:
            steps = forecast(order, query["target"])
    snapshot = dict(action=query["action"], token=token, comparison=comparison, paused=paused, forecast=steps)
    return dict(branch=current[11:] if current else "(detached)", head=head, entries=[], integration=snapshot)


try:
    print(json.dumps({"resolved": root, "git": remote_integration()}))
except (OSError, ValueError, KeyError, subprocess.SubprocessError):
    fail("Git operation failed or timed out. Check the working tree on the host.")
