#!/usr/bin/env python3
"""Self-test for the safety locks: python3 .claude/hooks/test_hooks.py  (local only, no network, no CI)."""
import json, os, subprocess, sys, tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))
GUARD = os.path.join(HERE, "guard.py")

def run(tool, **ti):
    env = dict(os.environ, CLAUDE_PROJECT_DIR=REPO)
    r = subprocess.run([sys.executable, GUARD], input=json.dumps({"tool_name": tool, "tool_input": ti}),
                       capture_output=True, text=True, env=env)
    return r.returncode

BLOCK = [
    ("Bash", {"command": "git push origin main"}),
    ("Bash", {"command": "cd /x && git push -u origin HEAD:main"}),
    ("Bash", {"command": "git push origin integration"}),
    ("Bash", {"command": "git push origin claude/x:refs/heads/integration"}),
    ("Bash", {"command": "git push --force origin claude/project-thread-abc"}),
    ("Bash", {"command": "git push origin +claude/x"}),
    ("Bash", {"command": "git push origin :claude/old"}),
    ("Bash", {"command": "git push --delete origin claude/old"}),
    ("Bash", {"command": "gh api -X PUT repos/enmaar/hobbies-app/pulls/3/merge"}),
    ("Bash", {"command": "gh api -X PUT repos/enmaar/hobbies-app/pulls/3/ccr/auto_merge -f merge_method=squash"}),
    ("Bash", {"command": "gh api repos/enmaar/hobbies-app/merges -f base=integration -f head=x"}),
    ("Bash", {"command": "gh workflow run build.yml"}),
    ("Bash", {"command": "gh api -X POST repos/enmaar/hobbies-app/actions/workflows/smoke.yml/dispatches -f ref=x"}),
    ("Bash", {"command": "gh pr merge 3"}),
    # P4-09b precondition 1 (D138): lab branch, deployment approvals, environments, rulesets, protection, secrets
    ("Bash", {"command": "git push origin lab"}),
    ("Bash", {"command": "git push origin claude/x:lab"}),
    ("Bash", {"command": "git push -u origin HEAD:refs/heads/lab"}),
    ("Bash", {"command": "gh api repos/enmaar/hobbies-app/git/refs -f ref=refs/heads/lab -f sha=abc"}),
    ("Bash", {"command": "gh api -X PATCH repos/enmaar/hobbies-app/git/refs/heads/lab -f sha=abc"}),
    ("Bash", {"command": "gh api -X DELETE repos/enmaar/hobbies-app/git/refs/heads/lab"}),
    ("Bash", {"command": "gh api repos/enmaar/hobbies-app/actions/runs/5/pending_deployments -f state=approved -F environment_ids[]=1"}),
    ("Bash", {"command": "gh api repos/enmaar/hobbies-app/actions/runs/5/pending_deployments"}),
    ("Bash", {"command": "gh api -X PUT repos/enmaar/hobbies-app/environments/lab-send -F wait_timer=0"}),
    ("Bash", {"command": "gh api -X DELETE repos/enmaar/hobbies-app/environments/lab-send/deployment-branch-policies/1"}),
    ("Bash", {"command": "gh api -X PUT repos/enmaar/hobbies-app/environments/lab-send/secrets/FIN_X --input x.json"}),
    ("Bash", {"command": "gh api repos/enmaar/hobbies-app/rulesets -f name=x"}),
    ("Bash", {"command": "gh api -X DELETE repos/enmaar/hobbies-app/rulesets/42"}),
    ("Bash", {"command": "gh api -X PUT repos/enmaar/hobbies-app/branches/lab/protection --input p.json"}),
    ("Bash", {"command": "gh api -X PUT repos/enmaar/hobbies-app/actions/secrets/FIN_X -f encrypted_value=x"}),
    ("Bash", {"command": "gh api -X POST repos/enmaar/hobbies-app/actions/variables -f name=x -f value=y"}),
    ("Bash", {"command": "curl -X POST https://api.github.com/repos/enmaar/hobbies-app/actions/runs/5/pending_deployments"}),
    ("Bash", {"command": "curl -X PUT https://api.github.com/repos/enmaar/hobbies-app/environments/lab-admin"}),
    # Review round 1: GraphQL, gh secret/variable/ruleset, git global options, a tag named lab
    ("Bash", {"command": "gh api graphql -f query='mutation{approveDeployments(input:{workflowRunId:\"x\",environmentIds:[\"y\"]}){clientMutationId}}'"}),
    ("Bash", {"command": "gh api graphql -f query='mutation{updateRef(input:{refId:\"x\",oid:\"y\",force:true}){clientMutationId}}'"}),
    ("Bash", {"command": "gh api graphql -f query='mutation{createRef(input:{repositoryId:\"x\",name:\"refs/heads/lab\",oid:\"y\"}){clientMutationId}}'"}),
    ("Bash", {"command": "gh api graphql -f query='mutation{updateEnvironment(input:{environmentId:\"x\",preventSelfReview:false}){clientMutationId}}'"}),
    ("Bash", {"command": "gh api graphql -f query='mutation{deleteBranchProtectionRule(input:{branchProtectionRuleId:\"x\"}){clientMutationId}}'"}),
    ("Bash", {"command": "gh api -H 'X: y' graphql -f query='mutation{deleteRepositoryRuleset(input:{repositoryRulesetId:\"x\"}){clientMutationId}}'"}),
    ("Bash", {"command": "curl -X POST https://api.github.com/graphql -d '{\"query\":\"mutation{approveDeployments(input:{}){clientMutationId}}\"}'"}),
    ("Bash", {"command": "gh secret set FIN_GATEWAY_PASSWORD --env lab-send --body x"}),
    ("Bash", {"command": "gh secret delete FIN_DB_HOST --env lab-send"}),
    ("Bash", {"command": "gh variable set X --body y"}),
    ("Bash", {"command": "gh ruleset delete 42"}),
    ("Bash", {"command": "git -c user.name=x push origin HEAD:lab"}),
    ("Bash", {"command": "git --git-dir=.git --work-tree=. push origin HEAD:main"}),
    ("Bash", {"command": "git -c core.x=y -C /tmp push origin HEAD:integration"}),
    ("Bash", {"command": "git push origin HEAD:refs/tags/lab"}),
    # review round 2 (A-m5, B-F5)
    ("Bash", {"command": "git push --tags origin"}),
    ("Bash", {"command": "git push --follow-tags origin claude/x"}),
    ("Bash", {"command": "gh api -X PUT repos/enmaar/hobbies-app/contents/x.txt -f message=m -f content=eA== -f branch=lab"}),
    ("Bash", {"command": "gh api -X PUT repos/enmaar/hobbies-app/contents/x.txt -f message=m -f content=eA== -f branch=main"}),
    ("Bash", {"command": "gh api -X POST repos/enmaar/hobbies-app/branches/claude/x/rename -f new_name=lab"}),
    ("Bash", {"command": "gh api graphql -f query='mutation{createCommitOnBranch(input:{}){clientMutationId}}'"}),
    ("Bash", {"command": "gh api graphql -F query=@/tmp/q.graphql"}),
    ("Bash", {"command": "gh api graphql --input /tmp/q.json"}),
    ("Bash", {"command": "curl -X POST https://api.github.com/graphql --data @/tmp/q.json"}),
    # verification of the round-2 fix (V3 F-3, F-4)
    ("Bash", {"command": "gh api -X PUT repos/enmaar/hobbies-app/contents/x.txt -f message=m -f content=eA=="}),
    ("Bash", {"command": "gh api -X PUT repos/enmaar/hobbies-app/contents/x.txt --input /tmp/body.json"}),
    ("Bash", {"command": "curl -X PUT https://api.github.com/repos/enmaar/hobbies-app/contents/x -d '{\"message\":\"m\"}'"}),
    ("Bash", {"command": "git push origin 'refs/tags/*:refs/tags/*'"}),
    ("Bash", {"command": "gh api -X POST repos/enmaar/hobbies-app/git/refs -f ref=refs/tags/lab -f sha=abc"}),
    ("Bash", {"command": "gh release create lab --notes x"}),
    # fix verification V4 (finding 1)
    ("Bash", {"command": "git push origin HEAD:heads/main"}),
    ("Bash", {"command": "git -c remote.origin.push=HEAD:refs/heads/main push origin"}),
    ("Bash", {"command": "git push origin 'HEAD:ma\"\"in'"}),
    ("Bash", {"command": "(git push origin HEAD:main)"}),
    ("Bash", {"command": "git config alias.p push"}),
    ("Bash", {"command": "gh api --method=PATCH repos/enmaar/hobbies-app/git/refs/heads/main -f sha=abc"}),
    ("Edit", {"file_path": os.path.join(REPO, "master-kit/prompts/B30.md")}),
    ("Write", {"file_path": "master-kit/v1.1/MANIFEST.tsv"}),
    ("Write", {"file_path": "master-kit/Hobbies_Ultimate_Master_Development_Kit.pdf"}),
    ("Write", {"file_path": os.path.join(REPO, "app/release.keystore")}),
    ("Write", {"file_path": os.path.join(REPO, "supabase/.env")}),
]
ALLOW = [
    ("Bash", {"command": "gh api -X PUT repos/enmaar/hobbies-app/contents/x.txt -f message=m -f content=eA== -f branch=claude/project-thread-x"}),
    ("Bash", {"command": "gh release create hobbies-test-999 --notes x"}),
    ("Bash", {"command": "git push -u origin claude/project-thread-8kv1vc"}),
    ("Bash", {"command": "git fetch origin integration && git merge --no-edit FETCH_HEAD"}),
    ("Bash", {"command": "git checkout -B claude/x origin/integration"}),
    ("Bash", {"command": "gh api repos/enmaar/hobbies-app/pulls -X POST -f base=integration -f head=claude/x -f title=t"}),
    ("Bash", {"command": "gh api -X POST repos/enmaar/hobbies-app/actions/runs/123/rerun-failed-jobs"}),
    ("Bash", {"command": "grep -rn main CLAUDE.md"}),
    ("Bash", {"command": "gh api repos/enmaar/hobbies-app/environments"}),
    ("Bash", {"command": "gh api repos/enmaar/hobbies-app/rulesets"}),
    ("Bash", {"command": "gh api repos/enmaar/hobbies-app/branches/lab"}),
    ("Bash", {"command": "git push -u origin claude/lab-notes"}),
    ("Bash", {"command": "gh api graphql -f query='query{viewer{login}}'"}),
    ("Bash", {"command": "gh secret list --env lab-send"}),
    ("Bash", {"command": "git -c color.ui=never push -u origin claude/project-thread-x"}),
    ("Edit", {"file_path": os.path.join(REPO, "master-kit/prompts/B25.md")}),
    ("Edit", {"file_path": os.path.join(REPO, "master-kit/v1.1/AMENDMENTS.md")}),
    ("Edit", {"file_path": os.path.join(REPO, "master-kit/EXECUTION_ORDER.md")}),
    ("Write", {"file_path": os.path.join(REPO, "app/hobbies-test.keystore")}),
    ("Write", {"file_path": "/tmp/scratch.env"}),
    ("Write", {"file_path": os.path.join(REPO, "app/src/main/java/com/hobbies/tracker/MainActivity.kt")}),
]

fails = 0
for tool, ti in BLOCK:
    if run(tool, **ti) != 2:
        print("FAIL (should block):", tool, ti); fails += 1
for tool, ti in ALLOW:
    if run(tool, **ti) != 0:
        print("FAIL (should allow):", tool, ti); fails += 1

# privacy scan on files: a fake token must be found, a clean file must pass
scan = os.path.join(HERE, "privacy_scan.py")
with tempfile.TemporaryDirectory() as d:
    bad = os.path.join(d, "bad.md"); good = os.path.join(d, "good.md")
    open(bad, "w").write("token = ghp_" + "a" * 36 + "\n")
    open(good, "w").write("Nothing secret here.\n")
    env = dict(os.environ, HOBBIES_PRIVATE_TERMS=os.path.join(d, "none.txt"))
    if subprocess.run([sys.executable, scan, "--files", bad], capture_output=True, env=env).returncode != 2:
        print("FAIL: scan missed a fake GitHub token"); fails += 1
    if subprocess.run([sys.executable, scan, "--files", good], capture_output=True, env=env).returncode != 0:
        print("FAIL: scan flagged a clean file"); fails += 1
    terms = os.path.join(d, "terms.txt"); open(terms, "w").write("# test list\nsecretplace\n")
    open(good, "a").write("We meet at SecretPlace.\n")
    if subprocess.run([sys.executable, scan, "--files", good], capture_output=True,
                      env=dict(os.environ, HOBBIES_PRIVATE_TERMS=terms)).returncode != 2:
        print("FAIL: scan missed a private term"); fails += 1

total = len(BLOCK) + len(ALLOW) + 3
print("%d/%d checks passed" % (total - fails, total))
sys.exit(1 if fails else 0)
