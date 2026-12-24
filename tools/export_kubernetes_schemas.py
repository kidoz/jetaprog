"""Generate the offline field catalog from a pinned Kubernetes OpenAPI release."""
import json
from pathlib import Path
from urllib.request import urlopen

VERSION = "v1.34.0"
BASE = f"https://raw.githubusercontent.com/kubernetes/kubernetes/{VERSION}/api/openapi-spec/v3/"
OUTPUT = Path(__file__).resolve().parents[1] / "plugins/bundled/infrastructure/src/jvmMain/resources/kubernetes.json"
GROUPS = (
    "api__v1", "apis__apps__v1", "apis__batch__v1", "apis__networking.k8s.io__v1",
    "apis__rbac.authorization.k8s.io__v1", "apis__autoscaling__v2", "apis__policy__v1",
    "apis__storage.k8s.io__v1", "apis__apiextensions.k8s.io__v1",
    "apis__scheduling.k8s.io__v1", "apis__admissionregistration.k8s.io__v1",
)


def compact(schema):
    result = {k: schema[k] for k in ("type", "required", "enum", "format", "x-kubernetes-preserve-unknown-fields",
                                     "x-kubernetes-int-or-string") if k in schema}
    ref = schema.get("$ref") or (schema.get("allOf") or [{}])[0].get("$ref")
    if ref:
        result["ref"] = ref.split("/")[-1]
    if "properties" in schema:
        result["properties"] = {name: compact(prop) for name, prop in schema["properties"].items()}
    for key in ("additionalProperties", "items"):
        if isinstance(schema.get(key), dict):
            result[key] = compact(schema[key])
    return result


def main():
    types, resources = {}, {}
    for group in GROUPS:
        with urlopen(BASE + group + "_openapi.json", timeout=30) as response:
            schemas = json.load(response)["components"]["schemas"]
        for name, definition in schemas.items():
            types[name] = compact(definition)
            for identity in definition.get("x-kubernetes-group-version-kind", []):
                key = "/".join(identity[field] for field in ("group", "version", "kind") if identity[field])
                resources[key] = name
    OUTPUT.write_text(json.dumps(dict(version=VERSION, resources=resources, types=types),
                                 sort_keys=True, separators=(",", ":")) + "\n")
    print(VERSION, len(resources), "resources,", len(types), "types")


if __name__ == "__main__":
    main()
