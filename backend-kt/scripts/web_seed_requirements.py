"""Generate the Web seed's property type contract from the exact published Style API."""

import argparse
import hashlib
import json
from pathlib import Path


def used_properties(node):
    if isinstance(node, dict):
        for key, value in node.items():
            if key in {"property", "prop"}:
                yield value
            else:
                yield from used_properties(value)
    elif isinstance(node, list):
        for element in node:
            yield from used_properties(element)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("meta", type=Path)
    parser.add_argument("--plasma-commit", required=True)
    parser.add_argument("--core-version", required=True)
    default_overrides = Path(__file__).resolve().parents[2] / "js/cli/local/data/seed-overrides.json"
    parser.add_argument("--seed-overrides", type=Path, default=default_overrides,
                        help="Seed overrides JSON from the CLI source checkout")
    args = parser.parse_args()
    resources = Path(__file__).resolve().parents[1] / "ds-service/feature-components/src/main/resources"
    package = (resources / "component-seeds.json").read_bytes()
    meta = args.meta.read_bytes()
    components = {component["componentName"]: component for component in json.loads(meta)}
    # Runtime enum overrides also support releases older than the property.
    # Only the sdds-serv Style API properties are mandatory on every candidate.
    overrides_file = args.seed_overrides
    if not overrides_file.is_file():
        parser.error("Provide the CLI seed overrides file using --seed-overrides")
    optional = {}
    for override in json.loads(overrides_file.read_bytes())["components"]:
        for combination in override["combinations"]:
            optional.setdefault(override["name"], set()).update(
                prop for prop, entry in combination["props"].items() if entry["type"] == "enum"
            )
    requirements = {}
    for seed in json.loads(package)["components"]:
        name = seed["name"]
        types = {}
        for param in components[name]["params"]:
            prop = param.get("id", param["paramName"])
            if types.setdefault(prop, param["type"]) != param["type"]:
                raise ValueError(f"{name}.{prop} has conflicting property types")
        required = set(used_properties(seed)) - (optional.get(name, set()) - types.keys())
        requirements[name] = {prop: types[prop] for prop in sorted(required)}
    manifest = {
        "plasmaCommit": args.plasma_commit,
        "coreVersion": args.core_version,
        "metaSha256": hashlib.sha256(meta).hexdigest(),
        "seedSha256": hashlib.sha256(package).hexdigest(),
        "properties": requirements,
    }
    (resources / "web-seed-requirements.json").write_text(json.dumps(manifest, separators=(",", ":")) + "\n")


if __name__ == "__main__":
    main()
