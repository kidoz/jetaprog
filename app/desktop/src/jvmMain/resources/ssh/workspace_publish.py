# Only invoked from a verified integration. No GitHub tokens or raw remote URLs cross SSH.
def publication():
    require_worktree()
    remotes = git("remote", "get-url", "--all", "origin")
    push = git("remote", "get-url", "--push", "--all", "origin")
    match = re.fullmatch(rb"(?:https://github\.com/|git@github\.com:|ssh://git@github\.com/)"
                         rb"([a-zA-Z0-9-]+/[a-zA-Z0-9_.-]+?)(?:\.git)?/?\n", remotes)
    if not match or push != remotes:
        fail("Configure one matching GitHub.com fetch and push URL for origin on the SSH host.")
    repository = match.group(1).decode("ascii")
    current, head = current_head()
    if current != request["ref"] or head != request["head"]:
        fail("The target branch or commit changed. Verify the integration again.")
    folder = os.fsdecode(git("rev-parse", "--absolute-git-dir").rstrip(b"\n"))
    if any(os.path.lexists(os.path.join(folder, name)) for name in
           ("MERGE_HEAD", "CHERRY_PICK_HEAD", "REVERT_HEAD", "rebase-apply", "rebase-merge", "sequencer")):
        fail("Finish the Git operation on the target before publishing.")
    check_clean(current, head, "publishing a verified integration")
    expected = request.get("publish")
    if expected is not None:
        if repository != expected or not re.fullmatch(r"[a-zA-Z0-9-]+/[a-zA-Z0-9_.-]+", expected):
            fail("The publication repository changed. Refresh first.")
        destination = "refs/heads/jetaprog/verified-" + head[:12]
        git_env.update(GIT_NO_REPLACE_OBJECTS="1", GIT_SSH_COMMAND="ssh -o BatchMode=yes -o StrictHostKeyChecking=yes")
        # An empty expected value permits creation only. Never advance an existing branch.
        args = ["git", "-c", "maintenance.auto=false", "-c", "gc.auto=0", "push",
                "--no-follow-tags", "--recurse-submodules=no", "--force-with-lease=" + destination + ":",
                "--", remotes.decode("ascii").strip(), head + ":" + destination]
        result = subprocess.run(args, env=git_env, stdin=subprocess.DEVNULL,
                                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=35)
        if result.returncode:
            fail("Could not publish the new branch. Check GitHub before retrying.")
    return dict(repository=repository)


try:
    print(json.dumps(publication()))
except (OSError, ValueError, KeyError, subprocess.SubprocessError):
    fail("Could not verify publication. Check the SSH host and GitHub before retrying.")
