<div align="center">

# Spend

**Your spending, straight from your bank SMS.**

`Today ₹752 · Month ₹30,281`

[Download](../../releases/latest) · [What's new](CHANGELOG.md) · [Security](SECURITY.md)

<br>

<img src="docs/screenshots/home.png" width="230" alt="Home: this month against last month">
&nbsp;&nbsp;
<img src="docs/screenshots/month.png" width="230" alt="Month: where the money went">
&nbsp;&nbsp;
<img src="docs/screenshots/left.png" width="230" alt="Left this month, and the bills to come">

<sub>Demo data</sub>

</div>

## What it does

- **Reads your bank SMS** and keeps today and this month in the notification shade
- **Shows where it went**, by day, month and year, and by shop, tag or trip
- **Tells you what's left** this month, and which bills are coming
- **Splits with friends** and remembers who owes you
- **Counts once**: card bills, own transfers and repeated SMS are left out
- **Backs itself up**, encrypted, in your phone's own Google backup

Works with HDFC, SBI, ICICI and about 30 more Indian banks.

## Private

No sign-up, no ads, and no internet permission. The only automatic copy is that encrypted backup, and you can turn it off.

## Install

Android 12 or newer. Get the APK from [Releases](../../releases/latest), open it and tap **Grant permissions**.

If SMS is greyed out: **App info → ⋮ → Allow restricted settings**.

## Build

```bash
./gradlew testDebugUnitTest assembleDebug
```

Needs JDK 17 or newer and Android SDK 37. How the numbers are worked out: [docs/DESIGN.md](docs/DESIGN.md).

[MIT license](LICENSE)
