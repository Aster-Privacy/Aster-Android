<img width="200" alt="Aster" src="https://raw.githubusercontent.com/Aster-Privacy/.github/main/profile/aster_logo.png" />

# Aster Mail for Android

This repository contains the native Android app for Aster Mail, published on Google Play.

Aster Mail is a free, end-to-end encrypted mail service with open-source apps. Every message, subject line, and attachment between Aster users is encrypted locally on your device, and mail to an outside address is encrypted on your device whenever the recipient publishes an OpenPGP key. This means we have no way to read that email and we never will.

You can sign up at [aster.me](https://aster.me). A phone number and recovery email are not required.

## How it works

Messages between Aster accounts are end-to-end encrypted, including their subject lines. With compatible apps and keys, the X3DH handshake combines ML-KEM-768 with P-256 ECDH for post-quantum key exchange, and the Double Ratchet protects the messages that follow. Older sessions, OpenPGP delivery, and the OpenPGP copy of each attachment key use classical encryption. Mail you send outside Aster uses standard OpenPGP (Ed25519 and Curve25519) when the recipient publishes a key. Post-quantum key exchange applies only between Aster accounts.

Your keys are yours, and they are fully portable. You can export them and use them with GPG or any OpenPGP client. Encryption between Aster users needs no setup. To let people outside Aster find your public key, turn on **Publish to WKD** or **Publish to keyservers** in the encryption settings. Both are off by default.

Aster runs on a zero-access architecture located in Germany. Mail that arrives from outside Aster without OpenPGP encryption reaches our servers readable, and we encrypt it with your public key as soon as it arrives. Routing data such as sender and recipient addresses and timestamps stays visible to our servers, because mail can't be delivered without it.

## Getting started

Go to [aster.me](https://aster.me) to create a free account. If you would like to contribute code to Aster, see [CONTRIBUTING.md](https://github.com/Aster-Privacy/.github/blob/main/CONTRIBUTING.md) for instructions.

## Verify your download

Every APK we publish on [GitHub Releases](https://github.com/Aster-Privacy/Aster-Android/releases) and through F-Droid is signed with the Aster release certificate. Before you install an APK you downloaded, check that its signing certificate matches this one.

- **Package name:** `org.astermail.android`
- **SHA-256 certificate fingerprint:** `88:B0:A8:A6:FB:94:EE:73:A4:54:A0:F9:27:32:BD:40:8E:92:E5:1E:C1:E9:55:67:44:E5:F0:05:56:10:09:77`

To check a downloaded APK on a computer, run this command from the Android SDK build tools:

```
apksigner verify --print-certs Aster-Mail.apk
```

The `certificate SHA-256 digest` line must show the fingerprint above, in lowercase and without colons. To check the app on your phone, use a verification app such as AppVerifier with the package name and fingerprint above. After the first install, Android accepts an update only if it's signed with the same certificate.

If you install Aster Mail from Google Play, Google Play signs it with its own key, so that copy has a different fingerprint: `C2:0D:A2:1D:DA:9D:35:45:26:75:34:19:11:B0:01:E5:32:80:B5:C8:91:AB:90:9B:13:BF:27:63:77:40:A6:AF`. Because the certificates differ, you can't install a GitHub APK over a Google Play install, or the reverse, without uninstalling first.

## Community

Join our [Discord](https://discord.gg/R4XqRUfgWZ) to share feedback, ask questions, and contribute to the privacy community. You can also find us on [X](https://x.com/AsterPrivacy) and [Reddit](https://www.reddit.com/r/AsterPrivacy).

If you have any questions or security disclosures, email us at [hello@astermail.org](mailto:hello@astermail.org) or [security@astermail.org](mailto:security@astermail.org). **Do not open a public issue for security vulnerabilities.** Read [SECURITY.md](SECURITY.md) for the full security vulnerability disclosure process.

## License and trademarks

The source code is licensed under the [AGPL v3](LICENSE). The Aster names and logos are trademarks of Aster Communications Inc., and the license doesn't include the right to use them. If you share a modified version, give it its own name, logo, and app icon. Other companies' names and logos belong to their owners and appear only to identify those products. To ask for permission or report misuse, email [hello@astermail.org](mailto:hello@astermail.org).

## Contributing

We welcome contributions of all kinds. Read [CONTRIBUTING.md](https://github.com/Aster-Privacy/.github/blob/main/CONTRIBUTING.md) before opening a pull request.

By contributing to any Aster repository, you agree that your contributions will be licensed under [AGPL v3](https://www.gnu.org/licenses/agpl-3.0.en.html).
