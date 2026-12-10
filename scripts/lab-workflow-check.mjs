// P4-09b (D138, design §8 "defence in depth"): plain-text checks of the GitHub workflows, run in build.yml.
//  1. No workflow other than lab.yml names a lab environment or a FIN_ secret.
//  2. No workflow uses pull_request_target (it would hand secrets to pull-request code).
//  3. lab.yml starts only by workflow_dispatch, has the branch guard for refs/heads/lab, every job with an
//     environment needs that guard, and it never references a provider key.
//  4. (External review closeout) No workflow uses YAML anchors, aliases or merge keys, and no environment key hides
//     in a flow map ({ environment: ... }): both could smuggle a lab environment or an expression past rules 1 and 3.
//  5. (Closeout review round 1) Outside run/block text, no double-quoted value holds a backslash escape or runs over
//     a line (YAML would decode "lab\x2dsend" to lab-send); no `secrets: inherit`; toJSON( secrets ) with spaces too.
//     lab.yml: no always()/failure()/cancelled()/`success() ||` conditions, no continue-on-error, and the branch
//     guard really exits 1.
//  6. (Closeout review round 2) The same rules on DECODED YAML (scripts/lab-workflow-decode.py, PyYAML): every
//     `${{ }}` expression in any decoded string, job environments, job-level `uses`, `secrets: inherit`; and lab.yml's
//     structure: only workflow_dispatch, an exact one-step branch guard, every other job needs it with a plain
//     condition and a lab environment. A file that does not decode fails the check.
//  7. (Owner-approved bounded fix after the two internal rounds) lab.yml has only name/on/permissions/concurrency/jobs
//     at the top (no workflow-level env or defaults that could neutralize the guard, e.g. BASH_ENV or a default
//     shell); `${{ }}` expressions are read quote-aware (a `}}` inside '...' does not end them); duplicate keys and
//     workflow files with any-case .yml/.yaml extensions are checked.
// `--self-test` proves each rule catches a bad sample.
import { readFileSync, readdirSync } from "node:fs";
import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import { join } from "node:path";

const LAB_ENVS = /\b(lab-admin|lab-send|lab-reconcile)\b/i;
const FIN_SECRET = /(secrets|vars)\s*\.\s*FIN_|(secrets|vars)\s*\[|toJSON\s*\(\s*(secrets|vars)\s*\)|workflows\/lab\.ya?ml|secrets\s*:\s*inherit/i;

// YAML anchors (&a), aliases (*a) and merge keys (<<:) in a value or sequence position.
const ANCHOR = /(?:^|:|^\s*-)[ \t]+[&*][A-Za-z0-9_.-]+(?:[ \t]|$)|^[ \t]*<<[ \t]*:/m;
// A flow map that holds a key (not a shell ${VAR:-x} and not a GitHub ${{ }} expression).
const stripExpr = (s) => s.replace(/\$\{\{[\s\S]*?\}\}/g, "EXPR");
const FLOW_KEY = /(?:^|[^$])\{\s*["']?[A-Za-z_][\w-]*["']?\s*:(?:\s|$)/m;
const ENV_ANY = /(?:^|[\s{,])["']?environment["']?\s*:/gm;

// The YAML lines that are not the content of a block scalar (run: | ... text is shell, never decoded by YAML).
function structuralLines(code) {
  const out = [];
  let blockIndent = -1;
  for (const l of code.split("\n")) {
    const ind = l.search(/\S/);
    if (blockIndent >= 0) { if (ind === -1 || ind > blockIndent) continue; blockIndent = -1; }
    out.push(l);
    if (/:\s*[|>][-+0-9]*\s*$/.test(l)) blockIndent = ind;
  }
  return out;
}

function structural(name, code) {
  const out = [];
  for (const l of structuralLines(code)) {
    const dq = l.replace(/'[^']*'/g, "''");                       // single-quoted text: no escapes in YAML
    if (/"[^"]*\\/.test(dq)) { out.push(`${name}: a double-quoted value with a backslash escape (write it plainly)`); break; }
    if ((dq.match(/"/g) ?? []).length % 2 === 1) { out.push(`${name}: a double-quoted value runs over a line`); break; }
  }
  if (ANCHOR.test(code)) out.push(`${name}: uses a YAML anchor, alias or merge key (not allowed in workflows)`);
  if (FLOW_KEY.test(stripExpr(code))) out.push(`${name}: uses a flow map ({ key: value }); write the block form`);
  return out;
}

export function checkOther(name, text) {
  const out = [];
  const code = text.split("\n").filter((l) => !/^\s*#/.test(l)).join("\n");
  out.push(...structural(name, code));
  out.push(...decodedOther(name, text));
  if (LAB_ENVS.test(code)) out.push(`${name}: names a lab environment`);
  if (/OPENAI|PROVIDER_KEY/i.test(code)) out.push(`${name}: references a provider key (only lab.yml's generate job may)`);
  if (FIN_SECRET.test(code)) out.push(`${name}: reads a FIN_ secret`);
  if (/pull_request_target/.test(code)) out.push(`${name}: uses pull_request_target`);
  // Review round 2 (A-m6): an environment name built by an expression could spell a lab environment.
  // (Verification V3 F-6: any key order and quoted keys; every line indented under the environment key is checked.)
  const lines = code.split("\n");
  for (let k = 0; k < lines.length; k++) {
    const m = /^(\s*)(?:-\s*)?["']?environment["']?\s*:(.*)$/.exec(lines[k]);
    if (!m) continue;
    let dyn = m[2].includes("${{");
    for (let n = k + 1; n < lines.length && (lines[n].trim() === "" || lines[n].search(/\S/) > m[1].length); n++) dyn ||= lines[n].includes("${{");
    if (dyn) { out.push(`${name}: builds an environment name from an expression`); break; }
  }
  return out;
}

export function checkLab(text) {
  const out = [];
  const code = text.split("\n").filter((l) => !/^\s*#/.test(l)).join("\n");
  out.push(...structural("lab.yml", code));
  out.push(...decodedLab(text));
  const onBlock = (code.match(/^on:\n([\s\S]*?)^\S/m) ?? [])[1] ?? "";
  const triggers = [...onBlock.matchAll(/^ {2}([a-z_]+):/gm)].map((m) => m[1]);
  if (triggers.length !== 1 || triggers[0] !== "workflow_dispatch") out.push(`lab.yml: triggers must be only workflow_dispatch (found ${triggers.join(", ") || "none"})`);
  if (/pull_request_target|workflow_run|schedule:|repository_dispatch/.test(code)) out.push("lab.yml: forbidden trigger");
  if (!/\$GITHUB_REF" != "refs\/heads\/lab"/.test(code)) out.push("lab.yml: branch guard for refs/heads/lab missing");
  const jobs = code.split(/^ {2}(?=[a-z][a-z-]*:\n)/m).slice(1);
  for (const j of jobs) {
    const name = j.split(":")[0];
    if (/^\s{4}environment:/m.test(j) && !/^\s{4}needs: branch-guard$/m.test(j)) out.push(`lab.yml: job ${name} has an environment but does not need branch-guard`);
    const envs = (j.match(/^\s{4}environment:\s*(\S+)/m) ?? [])[1];
    if (envs && !LAB_ENVS.test(envs)) out.push(`lab.yml: job ${name} uses unknown environment ${envs}`);
  }
  // Every environment key in lab.yml must sit where the job parser above saw it (4 spaces under a 2-space job).
  const seen = jobs.filter((j) => /^\s{4}environment:/m.test(j)).length;
  const all = [...code.matchAll(ENV_ANY)].length;
  if (all !== seen) out.push(`lab.yml: ${all - seen} environment key(s) outside a recognised job`);
  // Job-level conditions only (a step's `if: always()` log check runs inside a job that already passed the guard).
  for (const m of code.matchAll(/^ {4}if:(.*)$/gm)) {
    if (/\b(always|failure|cancelled)\s*\(|success\s*\(\s*\)\s*\|\|/.test(m[1])) { out.push("lab.yml: a job condition that runs even when the branch guard failed"); break; }
  }
  if (/continue-on-error/.test(code)) out.push("lab.yml: continue-on-error is not allowed");
  if (!/if \[ "\$GITHUB_REF" != "refs\/heads\/lab" \]; then\n[^\n]*\n\s*exit 1\n\s*fi/.test(code)) out.push("lab.yml: the branch guard must exit 1");
  // P4-10: the provider key appears exactly once, as the plain environment secret of the `generate` job (lab-send).
  const keyRefs = [...code.matchAll(/OPENAI|PROVIDER_KEY|API_KEY/gi)].length;
  const genJob = jobs.find((j) => j.split(":")[0] === "generate") ?? "";
  const keyLine = /^ {10}OPENAI_API_KEY: \$\{\{ secrets\.OPENAI_API_KEY \}\}$/m;
  const rest = code.replace(keyLine, "");
  if (keyRefs && (!keyLine.test(genJob) || /OPENAI|PROVIDER_KEY|API_KEY/i.test(rest) || !/^\s{4}environment: lab-send$/m.test(genJob))) {
    out.push("lab.yml: a provider key may appear only once, as OPENAI_API_KEY of the generate job in lab-send");
  }
  if (!/permissions:\n\s+contents: read/.test(code)) out.push("lab.yml: permissions must be contents: read");
  if (!/persist-credentials: false/.test(code)) out.push("lab.yml: checkout must not keep credentials");
  // Review round 1: actions pinned by commit SHA and the driver installed only from the committed lockfile.
  for (const m of code.matchAll(/uses:\s*(\S+)/g)) if (!/@[0-9a-f]{40}$/.test(m[1])) out.push(`lab.yml: ${m[1]} is not pinned by commit SHA`);
  if (/npm (install|i)\b/.test(code) || !/npm ci\b/.test(code)) out.push("lab.yml: install the driver only with npm ci from the lockfile");
  if (/secrets\.FIN_EXPORT_PASSPHRASE|openssl enc/.test(code)) out.push("lab.yml: the export is encrypted to the owner's public key, not a passphrase");
  return out;
}

// ---- decoded rules ----
const DECODER = fileURLToPath(new URL("./lab-workflow-decode.py", import.meta.url));
export function decode(text) {
  return JSON.parse(execFileSync("python3", [DECODER], { input: text, encoding: "utf8", stdio: ["pipe", "pipe", "pipe"] }));
}
const STATUS_FN = /\b(always|success|failure|cancelled)\s*\(/i;
function* strings(x) {
  if (typeof x === "string") yield x;
  else if (Array.isArray(x)) for (const v of x) yield* strings(v);
  else if (x && typeof x === "object") for (const [k, v] of Object.entries(x)) { yield k; yield* strings(v); }
}
// The bodies of `${{ ... }}` expressions, as GitHub's template reader sees them: a `}}` inside a '...' literal ('' is
// an escaped quote) does not end the expression. An unterminated expression is returned whole (and judged).
function expressions(s) {
  const out = [];
  let i = s.indexOf("${{");
  while (i !== -1) {
    let k = i + 3, inStr = false, end = -1;
    for (; k < s.length; k++) {
      if (inStr) { if (s[k] === "'") { if (s[k + 1] === "'") k++; else inStr = false; } continue; }
      if (s[k] === "'") inStr = true;
      else if (s[k] === "}" && s[k + 1] === "}") { end = k; break; }
    }
    out.push(s.slice(i + 3, end === -1 ? s.length : end));
    i = end === -1 ? -1 : s.indexOf("${{", end + 2);
  }
  return out;
}
// Inside expressions only `secrets.NAME` / `vars.NAME` with a NAME that is not FIN_* may appear.
function exprProblems(name, doc, { allowFin = false } = {}) {
  const out = new Set();
  for (const s of strings(doc)) {
    if (LAB_ENVS.test(s)) out.add(`${name}: names a lab environment (decoded)`);
    for (const body of expressions(s)) {
      const e = body.replace(/[()]/g, ",").replace(/\s/g, "");
      for (const r of e.matchAll(/(?<![A-Za-z0-9_])(secrets|vars)(?![A-Za-z0-9_])(\.([A-Za-z_][A-Za-z0-9_]*))?/gi)) {
        if (!r[3] || (!allowFin && /^FIN_/i.test(r[3]))) out.add(`${name}: reads secrets or variables other than by a plain non-FIN_ name (decoded)`);
      }
    }
  }
  return [...out];
}
const envName = (e) => (e && typeof e === "object" ? e.name : e);
function decodedOther(name, text) {
  let doc;
  try { doc = decode(text); } catch { return [`${name}: does not decode as YAML (fails closed)`]; }
  const out = exprProblems(name, doc);
  for (const [jn, job] of Object.entries(doc?.jobs ?? {})) {
    if (!job || typeof job !== "object") continue;
    if ("environment" in job) {
      const e = envName(job.environment);
      if (typeof e !== "string" || e.includes("${{") || LAB_ENVS.test(e)) out.push(`${name}: job ${jn} environment must be a plain non-lab name (decoded)`);
    }
    if ("uses" in job && (typeof job.uses !== "string" || !job.uses.startsWith("./.github/workflows/") || /\/lab\.ya?ml$/i.test(job.uses))) {
      out.push(`${name}: job ${jn} calls a workflow that is not a local non-lab file (decoded)`);
    }
    if (job.secrets === "inherit") out.push(`${name}: job ${jn} uses secrets: inherit (decoded)`);
  }
  return out;
}
let GUARD_RUN = null;
function decodedLab(text) {
  let doc;
  try { doc = decode(text); } catch { return ["lab.yml: does not decode as YAML (fails closed)"]; }
  const out = exprProblems("lab.yml", doc, { allowFin: true }).filter((p) => !/lab environment/.test(p));
  const top = Object.keys(doc ?? {}).filter((k) => !["name", "on", "permissions", "concurrency", "jobs"].includes(k));
  if (top.length) out.push(`lab.yml: top-level ${top.join(", ")} not allowed (only name, on, permissions, concurrency, jobs) (decoded)`);
  const on = doc?.on;
  const trig = typeof on === "string" ? [on] : Array.isArray(on) ? on : Object.keys(on ?? {});
  if (trig.length !== 1 || trig[0] !== "workflow_dispatch") out.push("lab.yml: decoded triggers must be only workflow_dispatch");
  const jobs = doc?.jobs ?? {};
  const g = jobs["branch-guard"];
  const gKeys = g && typeof g === "object" ? Object.keys(g).sort().join(",") : "";
  const step = g?.steps?.[0];
  if (gKeys !== "runs-on,steps" || g.steps.length !== 1 || Object.keys(step ?? {}).sort().join(",") !== "name,run"
      || (GUARD_RUN !== null && step.run !== GUARD_RUN)) {
    out.push("lab.yml: the branch guard must be exactly one plain step with the fixed guard script (decoded)");
  }
  for (const [jn, job] of Object.entries(jobs)) {
    if (jn === "branch-guard") continue;
    const needs = Array.isArray(job?.needs) ? job.needs : [job?.needs];
    if (!needs.includes("branch-guard")) out.push(`lab.yml: job ${jn} does not need branch-guard (decoded)`);
    if (typeof job?.if !== "string" || STATUS_FN.test(job.if)) out.push(`lab.yml: job ${jn} needs a plain condition without status functions (decoded)`);
    if (job && "continue-on-error" in job) out.push(`lab.yml: job ${jn} has continue-on-error (decoded)`);
    if (job && "uses" in job) out.push(`lab.yml: job ${jn} calls another workflow (decoded)`);
    if (job && "environment" in job) {
      const e = envName(job.environment);
      if (typeof e !== "string" || !/^(lab-admin|lab-send|lab-reconcile)$/.test(e)) out.push(`lab.yml: job ${jn} has an environment that is not a plain lab name (decoded)`);
    }
  }
  return out;
}

export function checkAll(dir) {
  const out = [];
  for (const f of readdirSync(dir).filter((x) => /\.ya?ml$/i.test(x))) {
    const t = readFileSync(join(dir, f), "utf8");
    if (/^lab\.ya?ml$/i.test(f) && f !== "lab.yml") { out.push(`${f}: the lab workflow must be named exactly lab.yml`); continue; }
    out.push(...(f === "lab.yml" ? checkLab(t) : checkOther(f, t)));
  }
  return out;
}

// The fixed guard script: the one in the committed lab.yml as reviewed (sha256 pinned below).
import { createHash } from "node:crypto";
const GUARD_SHA = "0c3bd81b958d64c4e2c7537fc8942d6ab7d83599cf354c25563846c2ee21998d";
{
  const t = readFileSync(new URL("../.github/workflows/lab.yml", import.meta.url), "utf8");
  const run = decode(t)?.jobs?.["branch-guard"]?.steps?.[0]?.run ?? "";
  GUARD_RUN = createHash("sha256").update(run).digest("hex") === GUARD_SHA ? run : "\u0000guard script changed: update GUARD_SHA after review";
}

function selfTest() {
  const good = readFileSync(new URL("../.github/workflows/lab.yml", import.meta.url), "utf8");
  const cases = [
    ["other workflow naming lab-send", checkOther("x.yml", "jobs:\n  a:\n    environment: lab-send\n").length > 0],
    ["other workflow with an expression environment", checkOther("x.yml", "jobs:\n  a:\n    environment: ${{ format('lab-{0}', 'send') }}\n").length > 0],
    ["other workflow with an expression environment name", checkOther("x.yml", "jobs:\n  a:\n    environment:\n      name: ${{ inputs.e }}\n").length > 0],
    ["other workflow with an expression name after another key", checkOther("x.yml", "jobs:\n  a:\n    environment:\n      url: https://x\n      name: ${{ inputs.e }}\n").length > 0],
    ["other workflow with a quoted environment key", checkOther("x.yml", "jobs:\n  a:\n    \"environment\": ${{ inputs.e }}\n").length > 0],
    ["a plain environment in another workflow is fine", checkOther("x.yml", "jobs:\n  a:\n    environment: preview\n    steps:\n      - run: echo ${{ github.sha }}\n").length === 0],
    ["other workflow reading a FIN_ secret", checkOther("x.yml", "env:\n  A: ${{ secrets.FIN_DB_HOST }}\n").length > 0],
    ["pull_request_target", checkOther("x.yml", "on:\n  pull_request_target:\n").length > 0],
    ["comment mentioning lab-send is fine", checkOther("x.yml", "# never use lab-send here\non:\n  push:\n").length === 0],
    ["the real lab.yml passes", checkLab(good).length === 0],
    ["lab.yml with a push trigger", checkLab(good.replace("on:\n  workflow_dispatch:", "on:\n  push:\n  workflow_dispatch:")).length > 0],
    ["lab.yml without the branch guard", checkLab(good.replace('"$GITHUB_REF" != "refs/heads/lab"', '"$GITHUB_REF" != "refs/heads/x"')).length > 0],
    ["lab.yml job skipping the guard", checkLab(good.replace("needs: branch-guard\n    if: inputs.action == 'selfcheck'", "if: inputs.action == 'selfcheck'")).length > 0],
    ["lab.yml with an action pinned by tag", checkLab(good.replace(/actions\/checkout@[0-9a-f]{40}/, "actions/checkout@v4")).length > 0],
    ["lab.yml installing without the lockfile", checkLab(good.replace(/npm ci/g, "npm install")).length > 0],
    ["other workflow reading a FIN_ variable", checkOther("x.yml", "env:\n  A: ${{ vars.FIN_EXPORT_AGE_RECIPIENT }}\n").length > 0],
    ["other workflow with an anchor + alias environment", checkOther("x.yml", "env:\n  E: &e ${{ inputs.e }}\njobs:\n  a:\n    environment: *e\n").length > 0],
    ["other workflow with a merge key", checkOther("x.yml", "jobs:\n  a:\n    <<: *base\n").length > 0],
    ["other workflow with an inline environment map", checkOther("x.yml", "jobs:\n  a: { runs-on: ubuntu-latest, environment: ${{ inputs.e }} }\n").length > 0],
    ["other workflow with an inline environment name map", checkOther("x.yml", "jobs:\n  a:\n    environment: { name: ${{ inputs.e }} }\n").length > 0],
    ["shell ${VAR:-x} and && are not flagged", checkOther("x.yml", "jobs:\n  a:\n    steps:\n      - run: a && echo ${X:-y} 2>&1\n").length === 0],
    ["lab.yml with an alias", checkLab(good + "\n  extra: *x\n").length > 0],
    ["lab.yml with a job in flow style", checkLab(good.replace("\njobs:\n", "\njobs:\n  sneaky: { runs-on: ubuntu-latest, environment: lab-send, steps: [ { run: echo } ] }\n")).length > 0],
    ["lab.yml with an environment deeper than a job key", checkLab(good.replace("\njobs:\n", "\njobs:\n  sneaky:\n    runs-on: ubuntu-latest\n    strategy:\n      environment: lab-send\n")).length > 0],
    ["other workflow with an escaped lab environment", checkOther("x.yml", "jobs:\n  a:\n    environment: \"lab\\x2dsend\"\n").length > 0],
    ["other workflow with a quoted line continuation", checkOther("x.yml", "jobs:\n  a:\n    environment: \"lab-\\\n      send\"\n").length > 0],
    ["other workflow with an escaped FIN_ secret", checkOther("x.yml", "env:\n  A: \"${{ secrets.\\x46IN_DB_HOST }}\"\n").length > 0],
    ["other workflow with toJson( secrets )", checkOther("x.yml", "env:\n  A: ${{ toJson( secrets ) }}\n").length > 0],
    ["other workflow with secrets: inherit", checkOther("x.yml", "jobs:\n  a:\n    uses: ./.github/workflows/x.yml\n    secrets: inherit\n").length > 0],
    ["backslashes inside run text are fine", checkOther("x.yml", "jobs:\n  a:\n    steps:\n      - run: |\n          echo \"a\\nb\" | sed 's/\\x/y/'\n").length === 0],
    ["lab.yml job running even if the guard failed", checkLab(good.replace("if: inputs.action == 'install'", "if: always() && inputs.action == 'install'")).length > 0],
    ["lab.yml guard with continue-on-error", checkLab(good.replace("  branch-guard:\n    runs-on: ubuntu-latest\n", "  branch-guard:\n    runs-on: ubuntu-latest\n    continue-on-error: true\n")).length > 0],
    ["lab.yml guard that does not exit", checkLab(good.replace(/(refs\/heads\/lab" \]; then\n[^\n]*\n\s*)exit 1/, "$1true")).length > 0],
    ["comment ending in ': |' hiding an escaped environment", checkOther("x.yml", "jobs:\n  a:\n    environment: # see: |\n      name: \"lab\\x2dsend\"\n").length > 0],
    ["comment ending in ': |' hiding an escaped FIN_ secret", checkOther("x.yml", "env: # x: |\n  A: \"${{ secrets.\\x46IN_DB_HOST }}\"\n").length > 0],
    ["explicit-key environment expression", checkOther("x.yml", "jobs:\n  a:\n    ? environment\n    : ${{ inputs.e }}\n").length > 0],
    ["tagged-key environment expression", checkOther("x.yml", "jobs:\n  a:\n    !!str environment: ${{ inputs.e }}\n").length > 0],
    ["external reusable workflow", checkOther("x.yml", "jobs:\n  a:\n    uses: someone/repo/.github/workflows/w.yml@main\n    with:\n      e: lab-${{ 'send' }}\n").length > 0],
    ["toJSON(secrets.*)", checkOther("x.yml", "env:\n  A: ${{ toJSON(secrets.*) }}\n").length > 0],
    ["join(secrets.*, ',')", checkOther("x.yml", "env:\n  A: ${{ join(secrets.*, ',') }}\n").length > 0],
    ["toJSON((secrets))", checkOther("x.yml", "env:\n  A: ${{ toJSON((secrets)) }}\n").length > 0],
    ["a plain non-FIN_ secret is fine", checkOther("x.yml", "env:\n  A: ${{ secrets.HOBBIES_SIGNING_PASSWORD }}\n").length === 0],
    ["lab.yml condition '... || success()'", checkLab(good.replace("if: inputs.action == 'install'", "if: inputs.action == 'install' || success()")).length > 0],
    ["lab.yml block-scalar condition with always()", checkLab(good.replace("if: inputs.action == 'install'", "if: >-\n      always()")).length > 0],
    ["lab.yml quoted if key with always()", checkLab(good.replace("if: inputs.action == 'install'", "\"if\": always()")).length > 0],
    ["lab.yml guard step with if: false", checkLab(good.replace("      - name: Only from the owner-only lab branch\n", "      - name: Only from the owner-only lab branch\n        if: false\n")).length > 0],
    ["lab.yml guard step with a shell override", checkLab(good.replace("      - name: Only from the owner-only lab branch\n", "      - name: Only from the owner-only lab branch\n        shell: sh\n")).length > 0],
    ["lab.yml guard wrapped in ( ... ) || true", checkLab(good.replace('if [ "$GITHUB_REF" != "refs/heads/lab" ]; then', '( if [ "$GITHUB_REF" != "refs/heads/lab" ]; then').replace('echo "OK: running from lab', ') || true\n          echo "OK: running from lab')).length > 0],
    ["a file that does not decode fails closed", checkOther("x.yml", "jobs:\n  a: [\n").length > 0],
    ["lab.yml with a top-level defaults shell", checkLab(good.replace("\njobs:\n", "\ndefaults:\n  run:\n    shell: true {0}\njobs:\n")).length > 0],
    ["lab.yml with a top-level BASH_ENV", checkLab(good.replace("\njobs:\n", "\nenv:\n  BASH_ENV: $(echo 'exit 0' > /tmp/g; echo /tmp/g)\njobs:\n")).length > 0],
    ["lab.yml with a top-level GITHUB_REF", checkLab(good.replace("\njobs:\n", "\nenv:\n  GITHUB_REF: refs/heads/lab\njobs:\n")).length > 0],
    ["lab.yml with run-name", checkLab(good.replace("\njobs:\n", "\nrun-name: x\njobs:\n")).length > 0],
    ["guard job with its own env", checkLab(good.replace("  branch-guard:\n    runs-on: ubuntu-latest\n", "  branch-guard:\n    runs-on: ubuntu-latest\n    env:\n      BASH_ENV: /tmp/g\n")).length > 0],
    ["'}}' inside a quoted literal does not end the expression", checkOther("x.yml", "env:\n  A: ${{ format('}}') || secrets.FIN_DB_HOST }}\n").length > 0],
    ["comment trick + quoted '}}' + escaped FIN_", checkOther("x.yml", "env: # x: |\n  A: \"${{ format('}}') || secrets.\\x46IN_DB_HOST }}\"\n").length > 0],
    ["duplicate key fails closed", checkOther("x.yml", "jobs:\n  a:\n    environment: preview\n    environment: preview\n").length > 0],
    ["lab.yml with a provider key in the self-check job", checkLab(good.replace("FIN_GATEWAY_PASSWORD: ${{ secrets.FIN_GATEWAY_PASSWORD }}\n        run: |\n          set -o pipefail\n          node finance/run.mjs selfcheck", "OPENAI_API_KEY: ${{ secrets.OPENAI_API_KEY }}\n          FIN_GATEWAY_PASSWORD: ${{ secrets.FIN_GATEWAY_PASSWORD }}\n        run: |\n          set -o pipefail\n          node finance/run.mjs selfcheck")).length > 0],
    ["lab.yml with the provider key in the admin environment", checkLab(good.replace("    environment: lab-send\n    timeout-minutes: 120", "    environment: lab-admin\n    timeout-minutes: 120")).length > 0],
    ["lab.yml with the provider key from another secret name", checkLab(good.replace("OPENAI_API_KEY: ${{ secrets.OPENAI_API_KEY }}", "OPENAI_API_KEY: ${{ secrets.OTHER }}")).length > 0],
    ["lab.yml with the key printed in a step", checkLab(good.replace("          node finance/run.mjs generate", "          echo $OPENAI_API_KEY\n          node finance/run.mjs generate")).length > 0],
    ["the real lab.yml passes", checkLab(good).length === 0],
    ["another workflow naming the provider key", checkOther("x.yml", "env:\n  K: ${{ secrets.OPENAI_API_KEY }}\n").length > 0],
  ];
  let bad = 0;
  for (const [n, pass] of cases) { console.log((pass ? "PASS " : "FAIL ") + n); if (!pass) bad++; }
  if (bad) { console.log(`self-test: ${bad} failed`); process.exit(1); }
  console.log(`self-test: ${cases.length} passed`);
}

if (process.argv.includes("--self-test")) selfTest();
else {
  const problems = checkAll(new URL("../.github/workflows/", import.meta.url).pathname);
  for (const p of problems) console.log("::error::" + p);
  if (problems.length) process.exit(1);
  console.log("lab workflow checks: OK (no other workflow can reach the lab environments or FIN_ secrets)");
}
