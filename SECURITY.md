# Security

## Reporting a problem

If **Security → Report a vulnerability** is available on this repository, use it. Otherwise open an issue that says only that you found a security problem, without the details, and you will be asked for them privately. Never attach a debug bundle, CSV or real bank SMS; describe the message with made-up names and numbers.

## What protects your data

| | |
|---|---|
| Network | The app has no `INTERNET` permission, so it cannot send anything |
| Storage | SMS and edits are in the app's private storage, protected by Android's own encryption and app sandbox. The database has no second password of its own |
| Cloud copies | Android's own backup and device transfer copy two files: a nightly encrypted copy of Spend's data (SMS, payments, settings) and the key that opens it. Because they travel together, what protects them in your Google account is Android's encryption with your screen lock; without it Android skips them. On by default; turning it off in More removes the copy, and the next phone backup no longer holds it |
| Backup file (optional) | AES-256-GCM with a random 128-bit secret made on the phone. The same secret, written as a recovery code, is the spare. A changed file or wrong key is refused and nothing is replaced. A backup file already in place is never overwritten when backup is first turned on |
| Older backups with a password | Still open. AES-256-GCM; the key comes from your password with PBKDF2-SHA256 (600,000 rounds) |
| App lock | Android's fingerprint, face or PIN prompt. Errors never unlock. With the lock on, screenshots and the recent-apps preview are blocked |
| Other apps | Only Android itself can deliver SMS and notifications to the app. Another app can only hand it a PDF, which you confirm before anything is imported |
| Fake SMS | Only registered bank sender IDs are read; offers, requests and codes are never counted. Anything unsure is listed, not guessed |
| Lock screen | Amounts are marked private, so Android hides them there if you hide sensitive content |

## What it can't protect

- **Export CSV** and the **debug bundle** are not encrypted. The app says so before a bundle is made.
- If the key and the recovery code are both lost, a backup file can't be opened by anyone. Someone with both your backup file and the recovery code can open it.
- A rooted phone, or someone who can unlock yours, can reach the app's data. The app lock stops casual looking, not a forensic copy.
- The widget shows today's and this month's totals on the home screen while it is placed there.

## Permissions

| Permission | Why | When |
|---|---|---|
| Read / receive SMS | Bank alerts | Setup |
| Notifications, foreground service, start at boot | The Today · Month line | Setup |
| Ignore battery optimisation | Keeps that line from being cleared | Optional |
| Biometric | App lock | Optional |
| Contacts | Match with contacts | Only when you tap it |
| Notification access | Bank alerts from other apps you pick | Optional |
