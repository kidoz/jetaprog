# Shared by history previews and Git integration writes. Always inspect the actual commit objects.
git_env["GIT_NO_REPLACE_OBJECTS"] = "1"
stale = "Git state changed. Refresh and review the operation again."
manual = "Finish this Git operation manually on the host."


def valid_id(value):
    return re.fullmatch(r"[a-f0-9]{40}|[a-f0-9]{64}", value)


def verify_ref(ref, oid):
    if not ref.startswith(("refs/heads/", "refs/remotes/")) or not valid_id(oid):
        fail(stale)
    git("check-ref-format", ref)
    row = git("for-each-ref", "--count=1", "--format=%(refname) %(objectname) %(objecttype) %(symref)", ref)
    if row != (ref + " " + oid + " commit \n").encode():
        fail(stale)


def verify_point(point):
    if (not point["current"].startswith("refs/heads/") or point["ref"] == point["current"]
            or (point["current"], point["head"]) != current_head()):
        fail(stale)
    verify_ref(point["ref"], point["oid"])


def digest(value):
    return hashlib.sha256(json.dumps(value, sort_keys=True).encode()).hexdigest()


def history_commit(value, head):
    if not re.fullmatch(r"[a-f0-9]{40}|[a-f0-9]{64}", value) or len(value) != len(head):
        fail("Invalid commit identifier.")
    git("merge-base", "--is-ancestor", value, head)


def history_detail(query, head):
    revision = query["revision"]
    source = query.get("source")
    if source:
        verify_point(source)
        history_commit(revision, source["oid"])
        if not git("rev-list", "-1", revision, "^" + head).strip():
            fail("Choose an incoming commit outside the current branch.")
    else:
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
    detail = dict(revision=revision, parent=parent, message=message, files=files,
                  limited=limited, skipped=skipped, merge=" " in parents)
    # At a shallow boundary Git presents a non-root commit as an initial import.
    shallow_root = not parents and git("rev-parse", "--is-shallow-repository").strip() == b"true"
    if not (paths or base or skipped or limited or detail["merge"] or shallow_root) and files:
        current, tip = current_head()
        if tip != head:
            fail(stale)
        if current.startswith("refs/heads/"):
            plan = dict(current=current, head=head, revision=revision, source=source)
            plan["token"] = digest([plan, detail])
            detail["replay"] = plan
    return dict(detail=detail)
