#!/usr/bin/env python3
# P4-09b closeout r2: decode GitHub workflow YAML the way a YAML parser sees it (escapes, folded/quoted scalars, tags,
# explicit keys), so scripts/lab-workflow-check.mjs judges decoded values, not text. Reads one document on stdin,
# prints JSON. Any parse problem exits non-zero (the checker then fails closed). PyYAML is preinstalled on
# GitHub's ubuntu runners; no new dependency.
import json, sys
import yaml

def fix_on(doc):
    # PyYAML (YAML 1.1) reads the key `on` as the boolean True; GitHub reads it as "on".
    if isinstance(doc, dict) and True in doc:
        doc["on"] = doc.pop(True)
    return doc

def keys_to_str(x):
    if isinstance(x, dict):
        return {str(k): keys_to_str(v) for k, v in x.items()}
    if isinstance(x, list):
        return [keys_to_str(v) for v in x]
    return x

try:
    doc = fix_on(yaml.safe_load(sys.stdin.read()))
    print(json.dumps(keys_to_str(doc), default=str))
except Exception as e:  # noqa: BLE001
    print("decode error: " + str(e)[:200], file=sys.stderr)
    sys.exit(2)
