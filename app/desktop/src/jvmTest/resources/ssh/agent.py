#!/usr/bin/env python3
"""Offline ACP adapter for SSH tests. Persist a transcript in the disposable remote folder."""
import json
import os
from pathlib import Path
import sys


def send(**fields):
    print(json.dumps(dict(jsonrpc="2.0", **fields)), flush=True)


def event(kind, text):
    update = dict(sessionUpdate=kind + "_message_chunk", content=dict(type="text", text=text))
    send(method="session/update", params=dict(sessionId="saved-session", update=update))


def record(text):
    with open("events", "a") as out:
        print(text, file=out)


def answer(request_id, text):
    event("agent", "Reply ")
    event("agent", text)
    with open("history", "a") as out:
        print(json.dumps([text, "Reply " + text]), file=out)
    send(id=request_id, result=dict(stopReason="end_turn"))


for line in sys.stdin:
    message = json.loads(line)
    method = message.get("method")
    params = message.get("params", {})
    rid = message.get("id")
    if method == "initialize":
        caps = params.get("clientCapabilities", {})
        assert not caps.get("terminal") and not any(caps.get("fs", {}).values())
        record("initialize")
        if Path("unavailable").exists():
            sys.exit(1)
        send(id=rid, result=dict(protocolVersion=1, agentCapabilities=dict(loadSession=not Path("no-load").exists())))
    elif method in ("session/new", "session/load"):
        assert params["cwd"] == os.getcwd() and params["mcpServers"] == []
        record(method)
        if method == "session/new":
            Path("history").write_text("")
            send(id=rid, result=dict(sessionId="saved-session"))
        else:
            assert params["sessionId"] == "saved-session"
            if Path("reject").exists():
                send(id=rid, error=dict(code=-32602, message="Missing session"))
                continue
            for pair in Path("history").read_text().splitlines():
                question, response = json.loads(pair)
                event("user", question)
                event("agent", response)
            send(id=rid, result={})
    elif method == "session/prompt":
        assert params["sessionId"] == "saved-session"
        text = params["prompt"][0]["text"]
        record("prompt " + text)
        if text == "drop":
            sys.exit(0)
        elif text == "permission":
            waiting = rid
            options = [dict(optionId="once", name="Allow once", kind="allow_once")]
            tool = dict(toolCallId="job", title="Run tests", rawInput=dict(command="make test"))
            send(id="ask", method="session/request_permission",
                 params=dict(sessionId="saved-session", toolCall=tool, options=options))
        elif text == "wait":
            waiting = rid
            event("agent", "Waiting")
        else:
            answer(rid, text)
    elif method == "session/cancel":
        record("cancel")
        send(id=waiting, result=dict(stopReason="cancelled"))
    elif rid == "ask":
        result = message["result"]["outcome"]
        answer(waiting, result.get("optionId", "denied"))
