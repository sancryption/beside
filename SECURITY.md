# Security and confidentiality

Keep this repository private. Report a suspected secret, architecture-document disclosure, or sensitive recording directly to the repository owner using an established private channel; do not paste the material into issues or discussions. No public vulnerability reporting address has been configured.

If a secret is exposed, revoke/rotate it through the owner and assess history/artifacts before continuing publication. Deleting a working-tree file does not erase history. The foundation check scans repository candidates and staged files; it cannot prove the absence of all secrets or encoded copies. Human review remains required.

The scaffold requests no camera, microphone, network, or storage permissions. Future permission, consent, retention, encryption, cloud and provider contracts remain ARC-001 work. No security or assistive-safety certification is claimed.

Publish only the reviewed `main` branch with an explicit refspec. Never push `--mirror`, `--all`, or app-managed recovery/capture refs: local tooling can hold pre-removal snapshots containing confidential files. Such snapshots are not approved repository history and must not be transferred to GitHub. Do not treat a clean working tree alone as a complete confidentiality inspection.
