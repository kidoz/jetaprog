package su.kidoz.jetaprog.app.python

/**
 * Stdlib-only Python script executed via `python - <command> ...` with source on stdin.
 * Static `scan` never imports project modules; `json-schema` and `openapi` import
 * the selected module on request to evaluate Pydantic / FastAPI schema methods.
 */
internal const val PYTHON_AST_SCRIPT: String =
    """
import ast
import importlib.util
import json
import os
import re
import sys
import traceback
import urllib.error
import urllib.request

SKIP_DIRS = {
    ".git", ".venv", "venv", "node_modules", "__pycache__", ".mypy_cache",
    ".pytest_cache", ".ruff_cache", "build", "dist", ".tox", ".idea", ".gradle",
}
ROUTE_METHODS = {
    "get", "post", "put", "patch", "delete", "options", "head", "trace",
    "websocket", "api_route",
}
PATH_PARAM_RE = re.compile(r"\{([^{}:]+)")


def lit_str(node):
    if isinstance(node, ast.Constant) and isinstance(node.value, str):
        return node.value
    return None


def dotted_name(node):
    parts = []
    cur = node
    while isinstance(cur, ast.Attribute):
        parts.append(cur.attr)
        cur = cur.value
    if isinstance(cur, ast.Name):
        parts.append(cur.id)
        return ".".join(reversed(parts))
    return None


def short_name(node):
    name = dotted_name(node)
    return name.split(".")[-1] if name else None


def join_path(*parts):
    cleaned = [p.strip("/") for p in parts if p and p.strip("/")]
    return "/" + "/".join(cleaned) if cleaned else "/"


def kwarg_str(call, key, default=""):
    for kw in call.keywords:
        if kw.arg == key:
            val = lit_str(kw.value)
            return default if val is None else val
    return default


def call_arg_str(call, index, name=None):
    if name:
        for kw in call.keywords:
            if kw.arg == name:
                return lit_str(kw.value)
    if len(call.args) > index:
        return lit_str(call.args[index])
    return None


def module_for_path(file_path, root_dir, src_dir):
    if src_dir and os.path.isdir(src_dir) and file_path.startswith(src_dir.rstrip(os.sep) + os.sep):
        rel_base = os.path.relpath(file_path, src_dir)
    else:
        rel_base = os.path.relpath(file_path, root_dir)
    without_ext = rel_base[:-3] if rel_base.endswith(".py") else rel_base
    parts = without_ext.replace(os.sep, "/").split("/")
    if parts and parts[-1] == "__init__":
        parts = parts[:-1]
    if not parts or not all(p.isidentifier() for p in parts):
        return None
    return ".".join(parts)


def collect_modules(root_dir):
    src_dir = os.path.join(root_dir, "src")
    sys_paths = []
    if os.path.isdir(src_dir):
        sys_paths.append(src_dir)
    sys_paths.append(root_dir)
    files = []
    for dirpath, dirnames, filenames in os.walk(root_dir):
        dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
        for name in sorted(filenames):
            if name.endswith(".py"):
                files.append(os.path.join(dirpath, name))
        if len(files) >= 4000:
            files = files[:4000]
            break
    modules = {}
    for path in files:
        try:
            with open(path, "r", encoding="utf-8", errors="replace") as fh:
                text = fh.read()
            tree = ast.parse(text, filename=path)
        except Exception:
            continue
        module_name = module_for_path(path, root_dir, src_dir) or os.path.splitext(os.path.basename(path))[0]
        info = {
            "name": module_name,
            "file": path,
            "from_imports": {},
            "module_imports": {},
            "objects": {},
            "apps": [],
            "routes": [],
            "includes": [],
        }
        for node in tree.body:
            if isinstance(node, ast.ImportFrom) and node.module:
                for alias in node.names:
                    local = alias.asname or alias.name
                    info["from_imports"][local] = (node.module, alias.name)
            elif isinstance(node, ast.Import):
                for alias in node.names:
                    local = alias.asname or alias.name.split(".")[0]
                    info["module_imports"][local] = alias.name if alias.asname else alias.name.split(".")[0]
        for node in tree.body:
            if isinstance(node, ast.Assign) and isinstance(node.value, ast.Call):
                sname = short_name(node.value.func)
                if sname in ("APIRouter", "FastAPI"):
                    for target in node.targets:
                        if isinstance(target, ast.Name):
                            kind = "app" if sname == "FastAPI" else "router"
                            info["objects"][target.id] = {"kind": kind, "prefix": kwarg_str(node.value, "prefix")}
                            if kind == "app":
                                info["apps"].append({
                                    "module": module_name,
                                    "object": target.id,
                                    "factory": False,
                                    "file": path,
                                    "line": getattr(node, "lineno", 1),
                                })
            elif isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)):
                ret_short = short_name(node.returns) if node.returns else None
                has_fastapi_return = any(
                    isinstance(sub, ast.Call) and short_name(sub.func) == "FastAPI" for sub in ast.walk(node)
                )
                if ret_short == "FastAPI" or (has_fastapi_return and node.name.startswith(("create", "build", "make", "get"))):
                    info["apps"].append({
                        "module": module_name,
                        "object": node.name,
                        "factory": True,
                        "file": path,
                        "line": getattr(node, "lineno", 1),
                    })
                for dec in node.decorator_list:
                    if not isinstance(dec, ast.Call):
                        continue
                    dec_short = short_name(dec.func)
                    if dec_short not in ROUTE_METHODS:
                        continue
                    recv_full = dotted_name(dec.func)
                    if not recv_full or "." not in recv_full:
                        continue
                    receiver_local = recv_full.rsplit(".", 1)[0]
                    route_path = call_arg_str(dec, 0, "path")
                    if route_path is None or (route_path and not route_path.startswith("/")):
                        continue
                    if dec_short == "api_route":
                        methods = []
                        for kw in dec.keywords:
                            if kw.arg == "methods" and isinstance(kw.value, (ast.List, ast.Tuple)):
                                methods = [lit_str(m).upper() for m in kw.value.elts if lit_str(m)]
                        if not methods:
                            methods = ["GET"]
                    else:
                        methods = ["WEBSOCKET" if dec_short == "websocket" else dec_short.upper()]
                    params = [
                        a.arg
                        for a in (list(node.args.posonlyargs) + list(node.args.args) + list(node.args.kwonlyargs))
                        if a.arg not in ("self", "cls")
                    ]
                    path_params = list(dict.fromkeys(PATH_PARAM_RE.findall(route_path)))
                    missing = [p for p in path_params if p not in params]
                    info["routes"].append({
                        "receiver": receiver_local,
                        "route_path": route_path,
                        "methods": methods,
                        "handler": node.name,
                        "line": getattr(dec, "lineno", getattr(node, "lineno", 1)),
                        "missing_params": missing,
                    })
            for sub in ast.walk(node):
                if isinstance(sub, ast.Call) and short_name(sub.func) == "include_router":
                    recv_full = dotted_name(sub.func)
                    if not recv_full or "." not in recv_full or not sub.args:
                        continue
                    receiver_local = recv_full.rsplit(".", 1)[0]
                    target_name = dotted_name(sub.args[0])
                    if target_name:
                        info["includes"].append({
                            "receiver": receiver_local,
                            "target": target_name,
                            "prefix": kwarg_str(sub, "prefix"),
                        })
        modules[module_name] = info
    return modules


def resolve_object_ref(mod, local_name):
    if local_name in mod["objects"]:
        return (mod["name"], local_name)
    if local_name in mod["from_imports"]:
        m, orig = mod["from_imports"][local_name]
        return (m, orig)
    if "." in local_name:
        prefix, obj_name = local_name.rsplit(".", 1)
        if prefix in mod["module_imports"]:
            return (mod["module_imports"][prefix], obj_name)
    return None


def cmd_scan(root_dir):
    modules = collect_modules(root_dir)
    all_apps = []
    for m in modules.values():
        all_apps.extend(m["apps"])

    edges = {}
    for m in modules.values():
        for inc in m["includes"]:
            src = resolve_object_ref(m, inc["receiver"])
            dst = resolve_object_ref(m, inc["target"])
            if src and dst:
                edges.setdefault(src, []).append((dst, inc["prefix"]))

    routes_out = []
    seen_routes = set()
    visited_routers = set()
    app_roots = [(a["module"], a["object"]) for a in all_apps if not a["factory"]]

    for start in app_roots:
        node_acc = {}
        queue = [(start, "")]
        seen_acc = {(start, "")}
        while queue:
            nkey, acc = queue.pop(0)
            node_acc.setdefault(nkey, set()).add(acc)
            for dst, prefix in edges.get(nkey, []):
                new_acc = join_path(acc, prefix) if (acc or prefix) else ""
                if (dst, new_acc) not in seen_acc:
                    seen_acc.add((dst, new_acc))
                    queue.append((dst, new_acc))

        for (mod_name, obj_name), accs in node_acc.items():
            target_mod = modules.get(mod_name)
            if not target_mod:
                continue
            obj_info = target_mod["objects"].get(obj_name, {})
            router_prefix = obj_info.get("prefix", "")
            if obj_info.get("kind") == "router":
                visited_routers.add((mod_name, obj_name))
            for r in target_mod["routes"]:
                if r["receiver"] != obj_name:
                    continue
                for acc in accs:
                    full = join_path(acc, router_prefix, r["route_path"])
                    for method in r["methods"]:
                        dedupe = (method, full, target_mod["file"], r["handler"])
                        if dedupe in seen_routes:
                            continue
                        seen_routes.add(dedupe)
                        routes_out.append({
                            "method": method,
                            "path": full,
                            "route_path": r["route_path"],
                            "file": target_mod["file"],
                            "line": r["line"],
                            "handler": r["handler"],
                            "missing_params": r["missing_params"],
                        })

    for mname, m in modules.items():
        for obj_name, obj_info in m["objects"].items():
            if obj_info["kind"] != "router" or (mname, obj_name) in visited_routers:
                continue
            for r in m["routes"]:
                if r["receiver"] != obj_name:
                    continue
                full = join_path(obj_info.get("prefix", ""), r["route_path"])
                for method in r["methods"]:
                    dedupe = (method, full, m["file"], r["handler"])
                    if dedupe in seen_routes:
                        continue
                    seen_routes.add(dedupe)
                    routes_out.append({
                        "method": method,
                        "path": full,
                        "route_path": r["route_path"],
                        "file": m["file"],
                        "line": r["line"],
                        "handler": r["handler"],
                        "missing_params": r["missing_params"],
                    })

    routes_out.sort(key=lambda r: (r["path"], r["method"], r["line"]))
    all_apps.sort(key=lambda a: (a["file"], a["line"]))
    return {"apps": all_apps, "routes": routes_out}


def load_module_from_file(file_path, sys_path):
    for p in reversed(sys_path):
        if p and os.path.isdir(p) and p not in sys.path:
            sys.path.insert(0, p)
    spec = importlib.util.spec_from_file_location("jetaprog_schema_target", file_path)
    if spec is None or spec.loader is None:
        raise RuntimeError("Cannot load module from " + file_path)
    module = importlib.util.module_from_spec(spec)
    sys.modules["jetaprog_schema_target"] = module
    spec.loader.exec_module(module)
    return module


def cmd_json_schema(args):
    file_path, class_name = args[0], args[1]
    extra_paths = [p for p in args[2].split(os.pathsep) if p] if len(args) > 2 else []
    try:
        mod = load_module_from_file(file_path, extra_paths)
        model = getattr(mod, class_name, None)
        if model is None:
            raise RuntimeError("Class " + class_name + " was not found in the module")
        if not hasattr(model, "model_json_schema"):
            raise RuntimeError(class_name + " is not a Pydantic v2 BaseModel subclass")
        return {"ok": True, "data": model.model_json_schema()}
    except Exception:
        return {"ok": False, "error": traceback.format_exc(limit=8)}


def cmd_openapi(args):
    file_path, object_name, is_factory = args[0], args[1], args[2] == "1"
    extra_paths = [p for p in args[3].split(os.pathsep) if p] if len(args) > 3 else []
    try:
        mod = load_module_from_file(file_path, extra_paths)
        app = getattr(mod, object_name, None)
        if app is None:
            raise RuntimeError("App " + object_name + " was not found in the module")
        if is_factory:
            app = app()
        if not hasattr(app, "openapi"):
            raise RuntimeError(object_name + " does not expose .openapi()")
        return {"ok": True, "data": app.openapi()}
    except Exception:
        return {"ok": False, "error": traceback.format_exc(limit=8)}


def cmd_http(args):
    method, url, body = args[0].upper(), args[1], args[2]
    headers = {"Accept": "application/json"}
    data = None
    if body.strip():
        data = body.encode("utf-8")
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=10) as resp:
            payload = resp.read().decode("utf-8", errors="replace")
            return {"status": resp.status, "reason": str(resp.reason), "body": payload}
    except urllib.error.HTTPError as err:
        payload = err.read().decode("utf-8", errors="replace")
        return {"status": err.code, "reason": str(err.reason), "body": payload}
    except Exception as exc:
        return {"status": 0, "reason": type(exc).__name__, "body": str(exc)}


def main():
    command = sys.argv[1]
    if command == "scan":
        result = cmd_scan(sys.argv[2])
    elif command == "json-schema":
        result = cmd_json_schema(sys.argv[2:])
    elif command == "openapi":
        result = cmd_openapi(sys.argv[2:])
    elif command == "http":
        result = cmd_http(sys.argv[2:])
    else:
        result = {"error": "Unknown command " + command}
    sys.stdout.write(json.dumps(result))


main()
"""
