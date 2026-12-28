# Loaded after workspace_git_common.py. Run one reviewed argv without a shell or a terminal.
import selectors
import signal
import time

tail_limit = 16384
timeout_seconds = 600


def check_target():
    require_worktree()
    if current_head() != (request["ref"], request["head"]):
        fail("The target commit changed. Check Git history before verifying again.")
    folder = os.fsdecode(git("rev-parse", "--absolute-git-dir").rstrip(b"\n"))
    if any(os.path.lexists(os.path.join(folder, name)) for name in
           ("MERGE_HEAD", "CHERRY_PICK_HEAD", "REVERT_HEAD", "rebase-apply", "rebase-merge", "sequencer")):
        fail("Finish the Git operation on the target before verification.")
    check_clean(request["ref"], request["head"], "running checks")


def run_check():
    check_target()
    directory = os.path.realpath(request["directory"])
    if os.path.commonpath([root, directory]) != root or not os.path.isdir(directory):
        fail("Choose an existing working directory inside the target checkout.")
    arguments = request["arguments"]
    if not arguments or not all(isinstance(arg, str) and "\0" not in arg for arg in arguments):
        fail("Invalid verification command.")
    tail = bytearray()
    truncated = False
    deadline = time.monotonic() + timeout_seconds
    process = subprocess.Popen(arguments, cwd=directory, env=git_env, stdin=subprocess.DEVNULL,
                               stdout=subprocess.PIPE, stderr=subprocess.STDOUT, start_new_session=True)
    try:
        with selectors.DefaultSelector() as selector:
            selector.register(process.stdout, selectors.EVENT_READ)
            while True:
                left = deadline - time.monotonic()
                if left <= 0 or not selector.select(left):
                    raise subprocess.TimeoutExpired(arguments[0], timeout_seconds)
                block = os.read(process.stdout.fileno(), tail_limit)
                if not block:
                    break
                tail.extend(block)
                if len(tail) > tail_limit:
                    truncated = True
                    del tail[:-tail_limit]
            code = process.wait(timeout=max(0, deadline - time.monotonic()))
    except subprocess.TimeoutExpired:
        code = None
    finally:
        if process.poll() is None:
            with contextlib.suppress(ProcessLookupError):
                os.killpg(process.pid, signal.SIGKILL)
            process.wait()
        process.stdout.close()
    problem = None
    if code is None:
        problem = "Check timed out after 10 minutes."
    elif current_head() != (request["ref"], request["head"]):
        problem = "The check changed the target commit or branch. Review Git history."
    elif code == 0 and history_output("status", "--porcelain=v1", "--untracked-files=normal",
                                      "--ignore-submodules=none", "-z"):
        problem = "The check left changes on the target. Review Git status before retrying."
    text = tail.decode("utf-8", "replace")
    text = re.sub(r"\x1b\[[0-?]*[ -/]*[@-~]", "", text)
    text = re.sub(r"[\x00-\x08\x0b-\x1f\x7f-\x9f]", "", text.replace("\r", "\n"))
    return dict(exitCode=code, output=text, truncated=truncated, error=problem)


try:
    print(json.dumps(run_check()))
except (OSError, ValueError, KeyError, subprocess.SubprocessError):
    fail("Could not run the check. Verify the executable, directory and Git state on the host.")
