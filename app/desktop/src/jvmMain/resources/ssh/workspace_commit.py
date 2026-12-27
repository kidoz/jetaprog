# Loaded after workspace_git_common.py. Only the explicit commit runs the host's Git hooks.
git_env["GIT_NO_REPLACE_OBJECTS"] = "1"
identity_option = "user.useConfigOnly=true"


def identity(role):
    result = subprocess.run(command + ["-c", identity_option, "var", "GIT_" + role + "_IDENT"],
                            env=git_env, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=15)
    value = result.stdout.decode("utf-8").rsplit(" ", 2)[0]
    if (result.returncode or len(value) > 512 or re.search(r"[\x00-\x1f\x7f-\x9f]", value)
            or not re.fullmatch(r"[^\s<>][^<>]* <[^\s<>@]+@[^\s<>@]+>", value)):
        fail("Configure a valid Git " + role.lower() + " name and email on the SSH host, then review again.")
    return value


def review_index(path):
    current, head = current_head()
    if not current.startswith("refs/heads/"):
        fail("Switch to a local branch before committing.")
    for name in ("MERGE_HEAD", "CHERRY_PICK_HEAD", "REVERT_HEAD", "rebase-apply", "rebase-merge", "sequencer"):
        if os.path.exists(git("rev-parse", "--git-path", name).rstrip(b"\n")):
            fail("Finish the Git operation in progress on the host before committing.")
    raw = history_output("diff", "--cached", "--raw", "--no-abbrev", "--no-renames", "--no-ext-diff",
                         "--no-textconv", "--ignore-submodules=none", "--ita-invisible-in-index", "-z", "--")
    if not raw:
        fail("Stage changes on the host before committing.")
    parts = raw.split(b"\0")
    if parts.pop() or len(parts) % 2 or len(parts) > 400:
        fail("Review up to 200 staged files at a time. Reduce the staged set on the host.")
    files = []
    comparison = None
    for i in range(0, len(parts), 2):
        old, new, left, right, code = parts[i][1:].decode("ascii").split()
        name = parts[i + 1].decode("utf-8", "surrogateescape")
        if code == "U":
            fail("Resolve all conflicts on the host before committing.")
        if (not all(portable(part) for part in name.split("/")) or code not in ("A", "D", "M")
                or any(mode not in ("000000", "100644", "100755") for mode in (old, new))):
            fail("Excluded or unsupported staged paths. Review and unstage them on the host.")
        files.append(dict(path=name, code=code))
        if path == name:
            comparison = dict(path=name, oldMode=old, newMode=new, left=blob(old, left), right=blob(new, right))
    author = identity("AUTHOR")
    committer = identity("COMMITTER")
    key = json.dumps([current, head, author, committer]).encode()
    review = dict(token=hashlib.sha256(key + raw).hexdigest(), author=author, committer=committer,
                  files=files, comparison=comparison)
    return current, head, review


def reviewed(query):
    current, head, review = review_index(query.get("path", ""))
    if query.get("token") != review["token"]:
        fail("The branch, staged changes or identity changed. Review again.")
    return current, head, review


def create_commit(query):
    message = query["message"]
    if (not message.partition("\n")[0].strip() or len(message.encode()) > 8192
            or re.search(r"[\x00-\x08\x0b-\x1f\x7f-\x9f]", message)):
        fail("Enter a commit subject and keep the message within 8 KiB.")
    # Pin a private copy before rechecking the review. Concurrent staging stays in the real index.
    with tempfile.TemporaryDirectory() as folder:
        index = git("rev-parse", "--git-path", "index").rstrip(b"\n")
        snapshot = os.path.join(folder, "index")
        shutil.copyfile(index, snapshot)
        git_env["GIT_INDEX_FILE"] = snapshot
        current, head, review = reviewed(query)
        tree = git("write-tree").strip()
        result = subprocess.run(["git", "-c", identity_option, "commit", "--cleanup=verbatim", "--file=-"],
                                input=(message.rstrip("\n") + "\n").encode(), env=git_env, timeout=40,
                                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        if result.returncode:
            fail("Git refused the commit. Check the index, hooks and signing on the host.")
        branch, tip = current_head()
        parent = "" if head == "(initial)" else head
        metadata = git("show", "-s", "--no-show-signature", "--no-notes", "--format=%T%x00%P%x00%an <%ae>%x00%cn <%ce>",
                       tip, "--").rstrip(b"\n").split(b"\0")
        if branch != current or metadata != [tree, parent.encode(), review["author"].encode(), review["committer"].encode()]:
            fail("Commit differs from the review. Check Git history and hooks on the host.")
        created = history_log({}, tip)["commits"][0]
        return dict(branch=current[len("refs/heads/"):], head=tip, entries=[], created=created)


def remote_commit():
    require_worktree()
    action = request["git"]["action"]
    query = request["git"]["commit"]
    if action == "COMMIT":
        return create_commit(query)
    if action == "PREPARE_COMMIT":
        current, head, review = review_index("")
    elif action == "COMMIT_DIFF":
        current, head, review = reviewed(query)
        if not review["comparison"]:
            fail("Review staged files again.")
    else:
        fail("Unknown commit request.")
    return dict(branch=current[len("refs/heads/"):], head=head, entries=[], commit=review)


try:
    print(json.dumps({"resolved": root, "git": remote_commit()}))
except UnicodeError:
    fail("Git comparison requires UTF-8 text.")
except (OSError, ValueError, KeyError, subprocess.SubprocessError):
    fail("Commit request failed or timed out. Check the repository on the host.")
