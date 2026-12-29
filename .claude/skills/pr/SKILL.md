---
name: pr
description: Draft the pull request description from the diff and real test results
disable-model-invocation: true
---

Draft a PR description in English for the current branch.

1. Read `git diff origin/main...HEAD` and `git log origin/main..HEAD --oneline`.
2. Run `.\mvnw.cmd verify` and report the real result (tests run, failures).
3. Fill in every section of `.github/pull_request_template.md`. Keep it short.
4. Mutation checks reported by the author: $ARGUMENTS

Rules:
- Never claim a check that was not run in this session or reported by the author.
- If no mutation check was reported, write "Not provided" and tell me.
- If `verify` fails, stop and show the error. Do not draft the PR.
- Do not commit, push or open the PR. Print the Markdown in one code block.