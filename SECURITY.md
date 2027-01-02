# Security Policy

## Security Model & Scope

CloseTalker is an **offline-first, single-hop local radio messaging** application. Its core security boundaries are:

- **Offline-First Core & Minimal Network Scope**: Core messaging, discovery, and first-launch onboarding require zero internet connectivity, zero remote accounts, zero cloud push notifications, and zero telemetry. On Android, `android.permission.INTERNET` (with `android:usesCleartextTraffic="false"`) and `android.permission.REQUEST_INSTALL_PACKAGES` are declared strictly for optional, HTTPS-only GitHub Releases APK update checks verified against `SHA256SUMS`.
- **Single-Hop Direct Radio Transport**: All peer discovery and messaging occur strictly over direct single-hop local radio links (`hopCount == 1`, `maxHops == 1`). Multi-hop mesh relaying is rejected by the shared core contract.
- **Local Cryptographic Identity & End-to-End Encryption (E2EE)**: Device identity keys and session encryption keys are generated and stored locally on-device with no central key server.
- **What "Verified" Means**: Scanning someone's QR code saves their chat key, and the app shows **Verified** for them. If a different key later turns up for that person, the app warns you and doesn't send it messages. Without a scan, chats are still encrypted, but the other person's identity isn't confirmed. Typing a peer code only finds a nearby phone; it never verifies anyone.
- **QR Codes Are Public but Permanent**: A code holds a display name and public keys, so showing it doesn't expose messages or private keys. It does identify the same phone until its identity is reset, so avoid posting it publicly. Links that open the app always ask before trusting anyone.
- **Visible While Open**: While the app is open, or while the optional **Stay reachable in the background** switch is on (off by default), nearby devices can read its display name and device ID over Bluetooth. That ID stays the same until the identity is reset.
- **Private Notifications**: Message notifications are created on the phone, without any push service. They show who wrote, never what the message says.
- **Camera Use**: The camera is used only while the scanner is open. Frames are read on the phone and never saved or sent.
- **Repository & Supply-Chain Hygiene**: Secrets, signing keystores (`*.jks`, `*.keystore`, `*.p12`, `*.pem`, `*.mobileprovision`), environment files (`.env*`), and personal commit-email PII must never be committed to public history.

## Supported Versions

Security fixes are applied to the `main` branch and the latest release build.

| Version | Supported |
| ------- | --------- |
| `main`  | Yes       |

## Reporting a Vulnerability

**Please do not report security vulnerabilities through public GitHub issues or pull requests.**

Instead, report vulnerabilities privately using **GitHub Security Advisories** for this repository:

1. Navigate to the repository's **Security** tab on GitHub and click **Report a vulnerability** (`https://github.com/StripedLens/CloseTalker/security/advisories/new`).
2. Provide:
   - A clear description of the vulnerability and affected component (`shared`, `androidApp`, `iosApp`, or CI/build scripts).
   - Steps to reproduce or a minimal proof of concept.
   - Potential security impact (e.g., cryptographic weakness, unintended network access, key material exposure, or single-hop guardrail bypass).

### Response Expectations

- **Initial acknowledgment**: Within 3 business days.
- **Triage & remediation plan**: Within 7 business days for confirmed vulnerabilities.
- **Coordinated disclosure**: We will coordinate with reporters on a fix and public disclosure timeline once a patch is verified.
