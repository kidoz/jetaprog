# Loaded only for explicit Git sync requests, after workspace_git_common.py.
git_env.update(GIT_NO_REPLACE_OBJECTS="1", GIT_SSH_COMMAND="ssh -o BatchMode=yes -o StrictHostKeyChecking=yes")


def sync_point():
    current, head = current_head()
    if not current.startswith("refs/heads/") or head == "(initial)":
        fail("Check out a branch with a commit before syncing.")
    fmt = "%(upstream)%00%(upstream:remotename)%00%(upstream:remoteref)"
    raw = git("for-each-ref", "--count=1", "--format=" + fmt, current)
    tracking, remote, destination = raw.rstrip(b"\n").decode("utf-8").split("\0")
    if (not remote or remote == "." or remote.startswith("-") or not destination.startswith("refs/heads/")
            or tracking != "refs/remotes/" + remote + "/" + destination[len("refs/heads/"):]):
        fail("Set a remote upstream for this branch on the host before syncing.")
    urls = git("remote", "get-url", "--all", remote)
    push_urls = git("remote", "get-url", "--push", "--all", remote)
    if len(urls.splitlines()) != 1 or urls != push_urls:
        fail("Sync requires one matching fetch and push URL. Check the remote on the host.")
    mirror = git("config", "--type=bool", "--default=false", "--get", "remote." + remote + ".mirror")
    if mirror.strip() != b"false":
        fail("Mirror remotes cannot be synced here.")
    tip = git("for-each-ref", "--count=1", "--format=%(refname)%00%(objectname)%00%(symref)", tracking)
    oid = ""
    if tip:
        name, oid, symbolic = tip.decode("utf-8").rstrip("\n").split("\0")
        if symbolic or name != tracking:
            fail("Choose a direct upstream branch.")
    # Bind the review to the destination without returning a possibly sensitive URL.
    identity = "\0".join([current, head, remote, destination, tracking, oid]).encode("utf-8")
    token = hashlib.sha256(identity + b"\0" + urls).hexdigest()
    return dict(current=current, head=head, remote=remote, destination=destination,
                tracking=tracking, oid=oid, token=token)


def counts(point):
    if not point["oid"]:
        return 0, 0
    pair = point["head"] + "..." + point["oid"]
    out, incoming = git("rev-list", "--left-right", "--count", pair, "--").split()
    return int(incoming), int(out)


def require_snapshot(point):
    if sync_point() != point:
        fail("Branch or upstream changed. Open Sync again.")


def run_sync(args, message, capture=False):
    # Keep host-side hooks, including pre-push checks. Never relay Git output or URLs.
    options = ["git", "-c", "submodule.recurse=false", "-c", "maintenance.auto=false", "-c", "gc.auto=0"]
    result = subprocess.run(options + args, env=git_env, stdin=subprocess.DEVNULL,
                            stdout=subprocess.PIPE if capture else subprocess.DEVNULL,
                            stderr=subprocess.DEVNULL, timeout=30)
    if result.returncode:
        fail(message)
    return result.stdout


def check_peer(point):
    ref = point["destination"]
    raw = run_sync(["ls-remote", "--refs", "--exit-code", "--", point["remote"], ref],
                   "Cannot verify the upstream branch. Check access and fetch again.", True)
    if raw != (point["oid"] + "\t" + ref + "\n").encode("utf-8"):
        fail("Upstream changed. Fetch and review the new commits.")


def synchronize(action, point):
    current, head, oid = point["current"], point["head"], point["oid"]
    remote, ref = point["remote"], point["destination"]
    if action == "FETCH":
        run_sync(["fetch", "--no-prune", "--no-prune-tags", "--no-tags", "--no-recurse-submodules",
                  "--no-write-fetch-head", "--refmap=", "--", remote, ref + ":" + point["tracking"]],
                 "Fetch failed. Check the upstream branch and access on the host.")
    else:
        incoming, outgoing = counts(point)
        if not oid or (incoming and outgoing):
            fail("Fetch and resolve divergent history on the host.")
        if action == "PULL" and incoming:
            git("merge-base", "--is-ancestor", head, oid)
            check_peer(point)
            check_clean(current, head, "pulling")
            require_snapshot(point)
            run_sync(["-c", "branch." + current[len("refs/heads/"):] + ".mergeOptions=",
                      "merge", "--ff-only", "--no-edit", "--no-autostash", "--no-overwrite-ignore",
                      "--no-squash", "--no-stat", oid],
                     "Fast-forward refused. Check for file conflicts or unfinished Git operations on the host.")
        elif action == "PUSH" and outgoing:
            git("merge-base", "--is-ancestor", oid, head)
            check_peer(point)
            require_snapshot(point)
            run_sync(["push", "--no-force", "--no-follow-tags", "--recurse-submodules=no",
                      "--", remote, head + ":" + ref],
                     "Push refused. Check access, branch rules and upstream changes.")
        else:
            fail("No reviewed commits in this direction.")
    updated = sync_point()
    expected = oid if action == "PULL" else head
    if (updated["current"] != current or updated["head"] != expected or updated["tracking"] != point["tracking"]
            or not updated["oid"] or (action != "FETCH" and updated["oid"] != expected)):
        fail("Sync result unconfirmed. Verify the branch on the host.")
    return updated


def remote_sync():
    require_worktree()
    query = request["git"]
    action = query["action"]
    page = query.get("sync") or {}
    point = sync_point()
    if page.get("token") != point["token"] and (action != "SYNC" or page.get("token")):
        fail("Branch or upstream changed. Open Sync again.")
    if action != "SYNC":
        point = synchronize(action, point)
    incoming, outgoing = counts(point)
    show_out = page.get("outgoing", not incoming and bool(outgoing))
    offset = page.get("offset", 0)
    count = outgoing if show_out else incoming
    if offset < 0 or offset % 20 or (offset and offset >= count):
        fail("Invalid sync page. Open Sync again.")
    commits = []
    if count:
        start, end = point["head"], point["oid"]
        if show_out:
            start, end = end, start
        commits = history_log(dict(offset=offset), start + ".." + end)["commits"]
    require_snapshot(point)
    data = dict(upstream=point["tracking"][len("refs/remotes/"):], tip=point["oid"],
                token=point["token"], incoming=incoming, outgoing=outgoing, showingOutgoing=show_out,
                offset=offset, commits=commits, completed=action)
    return dict(branch=point["current"][len("refs/heads/"):], head=point["head"], entries=[], sync=data)


try:
    print(json.dumps({"resolved": root, "git": remote_sync()}))
except (OSError, ValueError, KeyError, subprocess.SubprocessError):
    fail("Git sync failed or timed out. Check the branch on the host before retrying.")
