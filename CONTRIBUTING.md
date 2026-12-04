# Contributing to Beside

Read `AGENTS.md` and `LICENSE-STATUS.md` first. This repository is public; the current development baseline and released task scope are recorded in AGENTS.md. ARC-001 remains open. Work only within the current authorized stage. Discuss consequential architecture, safety, retention, scope and acceptance changes with the owner before adoption.

Use a dedicated task branch from the latest appropriate reviewed dependency baseline and a focused pull request. Include the engineering task ID in meaningful commits, push regularly, describe behavior and boundaries, provide commands/results, and disclose assumptions or skipped checks. Review and CI checks are required before merging; do not automatically merge. Do not claim tests exist for unimplemented features. Preserve accessible interaction and local deterministic authority.

Run `python scripts/check_repository.py` and `python -m unittest discover -s tests/unit -p "test_*.py"`. With JDK 17 and Android SDK 35 available, run `./gradlew :core:check :apps:android:lintDebug :apps:android:assembleDebug` (Windows: `gradlew.bat`). Backend namespace checks do not require installing ML libraries.

Before staging, inspect every added file for secrets and private artifacts. Never commit the original architecture document or its complete reproduction. Do not upload it to issues, CI or pull requests. Use the PR template and sanitized evidence. No model weights, participant media, personal OCR content, local SDK paths, keys or real `.env` values belong in Git. Ignore rules are only a first barrier.

Use UTF-8 and EditorConfig conventions, explicit units/types, pinned tooling, concise module documents and owner-reviewed ADRs. Record experimental negatives as well as positives. Project licensing remains pending; do not add a license on the owner's behalf.
