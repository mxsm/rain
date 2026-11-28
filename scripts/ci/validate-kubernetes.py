"""Validate Rain against the API server of an ephemeral cluster containing namespace rain."""
import json
import subprocess


def dry_run(source, data=None, check=True):
    return subprocess.run(
        ["kubectl", "create", "--dry-run=server", "--validate=strict", "-o", "json", "-f", source],
        input=data, capture_output=True, text=True, check=check,
    )


manifest = json.loads(subprocess.check_output(
    ["kubectl", "apply", "--dry-run=server", "--validate=strict", "-o", "json",
     "-f", "deploy/kubernetes/rain.yaml"], text=True,
))
statefulset, = [item for item in manifest["items"] if item["kind"] == "StatefulSet"]
container, = [c for c in statefulset["spec"]["template"]["spec"]["containers"] if c["name"] == "rain-uidgenerator"]
references = container["envFrom"]
for kind, name in [("configMapRef", "rain-uidgenerator-config"), ("secretRef", "rain-uidgenerator-secret")]:
    reference, = [entry[kind] for entry in references if kind in entry]
    if reference["name"] != name:
        raise ValueError(f"Incorrect {kind} reference")
    print(f"Verified {kind}.name = {name}")

# Verify the schema catches a misplaced field, even if the positive manifest changes.
statefulset["metadata"]["name"] = "rain-schema-test"
statefulset["metadata"].pop("managedFields", None)
references[-1] = {"secretRef": {}, "name": "misplaced"}
rejected = dry_run("-", json.dumps(statefulset), check=False)
if rejected.returncode == 0 or 'unknown field' not in rejected.stderr or 'envFrom' not in rejected.stderr:
    raise RuntimeError(f"Expected strict envFrom rejection, received {rejected.stderr}")
print("Verified strict rejection of misplaced envFrom.name")
