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

class StrictLoader(yaml.SafeLoader):
    """GitHub refuses duplicate keys; PyYAML would silently keep the last one. Refuse them here (fails closed)."""

def _no_dupes(loader, node, deep=False):
    keys = set()
    for k, _ in node.value:
        key = loader.construct_object(k, deep=deep)
        try:
            if key in keys:
                raise yaml.constructor.ConstructorError(None, None, "duplicate key %r" % (key,), k.start_mark)
            keys.add(key)
        except TypeError:
            pass
    return loader.construct_mapping(node, deep=deep)

StrictLoader.add_constructor(yaml.resolver.BaseResolver.DEFAULT_MAPPING_TAG, _no_dupes)

try:
    doc = fix_on(yaml.load(sys.stdin.read(), Loader=StrictLoader))
    print(json.dumps(keys_to_str(doc), default=str))
except Exception as e:  # noqa: BLE001
    print("decode error: " + str(e)[:200], file=sys.stderr)
    sys.exit(2)
