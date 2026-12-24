# GitHub access (general guidance)

This repository intentionally contains **no tokens, scopes, or account details**.
Every collaborator sets up their own access locally:

```
gh auth login          # interactive, browser-based, token stays in your local config
gh auth status         # verify before pushing
```

- Never paste token values, scopes, or account-specific paths into files, issues,
  or commit messages.
- If a credential ever lands in this repository despite this rule: revoke it
  immediately at its provider, then arrange a coordinated history cleanup
  (see `AGENTS.md`, section "Before changing files" — history rewrites need
  explicit approval and coordination).
