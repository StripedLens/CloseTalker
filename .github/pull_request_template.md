## Summary

<!-- Briefly describe what this PR changes and why. -->

## Verification

<!-- Describe the tests, builds, or checks run to verify this change. -->

## Security & Privacy Checklist

- [ ] No secrets, API tokens, private keys, or signing artifacts (`*.jks`, `*.keystore`, `*.p12`, `*.pem`, `*.mobileprovision`, `.env*`) are included.
- [ ] All commits use a GitHub noreply address (or approved bot/domain) rather than a personal email.
- [ ] Offline-first guardrail preserved: `android.permission.INTERNET` remains explicitly removed (`tools:node="remove"`) and no cloud/network dependencies were added.
- [ ] Single-hop direct-peer contract (`hopCount == 1`, `maxHops == 1`) and local E2EE boundaries remain intact.
- [ ] Local `pre-commit` hooks and CI security checks pass.
