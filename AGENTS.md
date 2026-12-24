# Repository standards

These standards apply to every contributor and every agent working in this
repository. This file, the README, the source, tests, and build scripts are the
entry points; the agent-level rulebooks stay outside the repository.

## Scope of the repository

- The repository is not a personal workspace. It contains only content directly
  relevant to the app: source code, build files, resources, tests, and
  project/user documentation.
- Session notes, agent instructions in the process sense, research logs, dated
  findings documents, and personal working files stay outside the repository.
- New files and sections are written in English. User-facing app strings keep
  the product's chosen language; existing documentation is translated when it
  is touched, not rewritten wholesale without need.

## Before changing files

- Read this file and the relevant README, source, tests, and build scripts.
- Treat code, tests, build configuration, and manifests as the source of truth.
  Do not repeat a claim in documentation unless it matches the implementation.
- Keep changes focused. Do not mix refactoring, generated-file cleanup, and
  feature work unless they are inseparable.
- Preserve unrelated work and do not rewrite Git history without explicit
  approval and coordination.

## Documentation

- Keep the root README short and useful to a new contributor or user.
  Cover purpose, current status, privacy and network behavior, requirements,
  build and test commands, project layout, and links to detailed documentation.
- Update the README when setup steps, supported behavior, permissions,
  network use, data handling, or test commands change.
- Avoid duplicating version numbers. If a version must appear in documentation,
  identify its single source of truth and verify it against the build.
- Put durable API contracts, architecture decisions, and operational procedures
  in docs/. Mark research and investigation notes with date, sources, and
  whether conclusions are confirmed or provisional.
- Do not commit credentials, tokens, private account configuration, personal
  device logs, local machine paths, or session-specific notes.
- Document intentional third-party binaries and datasets with their source,
  version, and applicable license/attribution.

## Generated and local files

- Do not commit build outputs, caches, temporary files, local keystores, or
  generated test results. Add them to .gitignore where appropriate.
- Commit generated output only when it is an intentional distributable or
  required source asset; document why it is tracked.
- Keep dependency manifests and lockfiles consistent with the package manager
  and the repository's reproducible build/test process.

## Commits

- Make each commit one coherent, reviewable change.
- Use this format: type(scope): imperative summary
  Examples: docs(readme): correct build and privacy instructions
            fix(health): run backfill on startup
            test(ui): cover package download errors
- Use feat, fix, refactor, test, docs, build, or chore as needed.
- Explain motivation and relevant behavior in the commit body when the title
  is not enough. Mention tests run and known limitations where useful.
- Do not include personal names, notes in the process sense, secrets, or
  unrelated version details in commit messages.
- Do not rewrite existing commits just to make their style consistent.

## Validation

- Run the smallest relevant existing test/build command after a change.
- Update or add focused tests when behavior changes; do not add tests that
  merely restate implementation details.
- Report what was run and whether it passed, failed, or could not run.
- Before finalizing, review the diff for unrelated files, generated artifacts,
  stale documentation, and accidental private data.
