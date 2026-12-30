"""Opt-in client checks against disposable JetaProg test projects."""
import asyncio
import json
import os
import subprocess
import sys
import tempfile
import time
from pathlib import Path
from urllib.parse import urlparse

import httpx
from mcp import ClientSession
from mcp.client.streamable_http import streamable_http_client

config = Path(sys.argv[1])
server = json.loads(config.read_text())["mcpServers"]["jetaprog"]
url = server["url"]
assert urlparse(url).hostname in ("127.0.0.1", "localhost", "::1")
target = dict(schema=sys.argv[2], table="orders", columns=["id"])


async def sdk():
    async with httpx.AsyncClient(headers=server["headers"], trust_env=False) as http:
        async with streamable_http_client(url, http_client=http) as (read, write, _):
            async with ClientSession(read, write) as session:
                await session.initialize()
                assert "db_read" in {t.name for t in (await session.list_tools()).tools}
                context_uri = "jetaprog://database/schema"
                assert context_uri in {str(r.uri) for r in (await session.list_resources()).resources}
                context = (await session.read_resource(context_uri)).contents[0].text
                assert "orders" in context and "hidden" not in context and "column" in context
                prompts = {p.name for p in (await session.list_prompts()).prompts}
                assert {"database_query", "database_change"} <= prompts
                prompt = await session.get_prompt("database_query", {"goal": "Count orders"})
                assert "db_read" in prompt.messages[0].content.text
                result = await session.call_tool("db_connections", {})
                handle = result.structuredContent["connections"][0]["connection"]
                args = dict(target, connection=handle)
                result = await session.call_tool("db_read", args)
                assert result.structuredContent["rows"] == [["42"]]
                assert (await session.call_tool("db_read", dict(args, table="hidden"))).isError


def send(process, body):
    process.stdin.write(json.dumps(body) + "\n")
    process.stdin.flush()


def receive(process):
    line = process.stdout.readline()
    assert line, "Client exited before responding"
    return json.loads(line)


def codex(process):
    def call(method, params):
        send(process, dict(id=1, method=method, params=params))
        while True:
            message = receive(process)
            if message.get("id") == 1:
                assert "result" in message, method
                return message["result"]

    call("initialize", dict(clientInfo=dict(name="jp_fixture", version="1"),
                            capabilities=dict(experimentalApi=True)))
    send(process, dict(method="initialized"))
    thread = call("thread/start", dict(ephemeral=True, approvalPolicy="never"))["thread"]["id"]
    inventory = call("mcpServerStatus/list", dict(threadId=thread, serverName="jetaprog"))
    assert "db_read" in inventory["data"][0]["tools"]

    def tool(name, args):
        return call("mcpServer/tool/call", dict(threadId=thread, server="jetaprog", tool=name, arguments=args))

    handle = tool("db_connections", {})["structuredContent"]["connections"][0]["connection"]
    args = dict(target, connection=handle)
    assert tool("db_read", args)["structuredContent"]["rows"] == [["42"]]
    assert tool("db_read", dict(args, table="hidden"))["isError"]

    if sys.argv[3:] == ["--fixture-crud"]:
        connection, = tool("db_connections", {})["structuredContent"]["connections"]
        assert connection["access"] == "REVIEW"
        assert ((connection["engine"] == "SQLITE" and target["schema"] == "main") or
                (connection["engine"] == "POSTGRESQL" and target["schema"].startswith("http_")))
        assert connection["connection"] == handle
        reviewed_crud(tool, dict(connection=handle, schema=target["schema"], table="orders"))


def reviewed_crud(tool, table):
    def data(name, **args):
        return tool("db_" + name, args)["structuredContent"]

    def rows():
        return data("read", **table, columns=["id", "label"], where={"id": 43})["rows"]

    def change(n, expected_status, operation, **args):
        before = rows()
        preview = data("preview_change", **table, operation=operation, **args)["previewId"]
        assert rows() == before
        op = f"fixture-{n}"
        if expected_status == "rolled_back":
            result = data("transaction", connection=table["connection"], previewIds=[preview],
                          action="rollback", operationId=op)
        else:
            result = data("apply_change", previewId=preview, operationId=op)
        assert result["status"] == expected_status
        assert data("change_status", operationId=op)["status"] == expected_status

    assert not rows()
    for n, outcome in enumerate(["denied", "rolled_back", "committed"]):
        change(n, outcome, "insert", set={"id": 43, "label": "start"})
        assert rows() == ([["43", "start"]] if outcome == "committed" else [])
    change(3, "committed", "update", where={"id": 43}, expected={"label": "start"}, set={"label": "next"})
    assert rows() == [["43", "next"]]
    change(4, "committed", "delete", where={"id": 43}, expected={"label": "next"})
    assert not rows()
    print("Codex reviewed CRUD, denial, rollback and status checks passed", flush=True)


def claude(process):
    def control(subtype):
        send(process, dict(type="control_request", request_id=subtype, request=dict(subtype=subtype)))
        while True:
            message = receive(process)
            if message.get("type") == "control_response":
                reply = message["response"]
                if reply["request_id"] == subtype:
                    assert reply["subtype"] == "success", subtype
                    return reply["response"]

    control("initialize")
    for _ in range(50):
        servers = control("mcp_status")["mcpServers"]
        project = next(s for s in servers if s["name"] == "jetaprog")
        if project["status"] != "pending":
            break
        time.sleep(0.1)
    assert project["status"] == "connected", project["status"]
    assert "db_read" in {t["name"] for t in project["tools"]}


def run_client(home, check, command, **extra):
    env = dict(PATH=os.environ["PATH"], HOME=str(home), **extra)
    with subprocess.Popen(command, cwd=home, env=env, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                          stderr=subprocess.DEVNULL, text=True) as process:
        try:
            check(process)
        finally:
            process.terminate()


asyncio.run(asyncio.wait_for(sdk(), 15))
print("Python SDK discovery, scoped read and denial passed", flush=True)
with tempfile.TemporaryDirectory() as folder:
    home = Path(folder)
    (home / "config.toml").write_text(
        '[mcp_servers.jetaprog]\nurl = ' + json.dumps(url) + '\nbearer_token_env_var = "JP_TEST_TOKEN"\n'
    )
    run_client(home, codex, ["codex", "app-server"], CODEX_HOME=folder,
               JP_TEST_TOKEN=server["headers"]["Authorization"].removeprefix("Bearer "))
    print("Codex discovery, scoped read and denial passed", flush=True)
    run_client(home, claude, ["claude", "--print", "--verbose", "--strict-mcp-config",
                              "--mcp-config", str(config), "--input-format", "stream-json",
                              "--output-format", "stream-json"], CLAUDE_CONFIG_DIR=folder,
               CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC="1")
    print("Claude Code connection and tool discovery passed", flush=True)
