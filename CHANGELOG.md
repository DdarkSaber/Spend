# Changelog

## 2.2.1

- Home: the top shows one total and one comparison; the second amount under it is gone
- Fixed: Home's top total was a little high when a day had more refunds than spending

## 2.2.0

**New**
- Your year: a page for every year (total, months, where it went, money in) that opens down to the payments, and a year-by-year comparison
- Family by person: *For family* asks who and what for; Home and each person have their own page
- Tag or file many payments at once; trips made from tags; recently used tags first
- *Settled in GPay or Splitwise*
- Left this month: what can still be spent to stay at your usual month or budget, on Home and in the opened notification
- Coming up: what goes out before the next salary and how much to keep in the bank; cards whose bill didn't come by SMS are named
- Weekly recap: a page for every week, and a quiet Sunday notification (More → Notifications)
- Automatic backup with nothing to set up: every night an encrypted copy goes into your phone's own Google backup, and it is read back when Spend is installed again. No file to pick, no password. An extra copy in a file is optional, with a recovery code as its spare key
- Export CSV has eight more columns (own spend, tag, trip, shares)

**Changed**
- Home, the notification and the widget show your own spending; family money is shown beside it
- Pace, averages, largest purchase, forecast, budgets and habits compare own spending only
- The forecast no longer spreads rent, bills and subscriptions already paid over the days left
- Secondary text is brighter and the smallest text larger; warnings are no longer cut short; going back returns to where you were
- Fits small phones, large system text, landscape and tablets; amounts shrink rather than lose a digit, and turning the phone keeps your place
- The Today tile, the charts, the calendar and budgets warm from mint through soft orange to soft red as spending passes your usual
- Simpler pages: the backup page is two switches, a payment has two main buttons, and long explanations are gone
- Pieces of a chart never share a colour
- *For family* replaces Family · Home, Gift, Medical and Add-on card in the list; payments already filed under those still count as family

**Security**
- App lock: an error or a busy sensor asks for the phone PIN and never unlocks; turning the lock off asks too
- Backups no longer ask for a password; older ones made with a password still open
- The diagnostic log is off by default, kept in private storage, and deleted when switched off
- The debug bundle says what is in it before it is made, and is only copied to Downloads if you choose that
- The Gradle download is checked against its published checksum

## 2.1

Fixes from importing years of history (a Truecaller backup plus statements):

| | |
|---|---|
| 💵 **Foreign charges in ₹** | A card alert that prints the available limit ("USD 53.10 spent ... Avl Limit") is counted in rupees from the limit's drop. Others stay in *Worth a look* until you enter them or a statement covering them is imported; what you entered is then replaced by the statement's exact amount, never counted twice |
| 🧹 **History without doubles** | An alert saved twice in a backup, or sent twice in two wordings, counts once; hiding a copy no longer brings back its statement row |
| 🏷️ **More payees named** | HDFC card alerts written "at ..SHOP NAME_" now show the shop; bank placeholders ("{payeeName}", "DUMMY NAME") read as no name, so the transfer pairs with your own account or is asked about |
| ↩️ **Reversals are refunds** | "PUR ADJ", "reversal" and chargeback credits undo the spend instead of counting as money in |
| 🚫 **Not payments** | EMI-conversion offers and "min due" reminders are no longer counted as spends |
| 📈 **Investment and Transfer first** | "File it as" now starts with Investment, Transfer and Lent, so they aren't lost below the spend categories |
| ✖️ **Dismiss** | Every *Worth a look* card can be dismissed, and stays dismissed after restoring a backup |
| 🗃️ **Old cards counted** | Cards and accounts found only in an imported history file are tracked right away |

## 2.0

| | |
|---|---|
| 🧭 **Month, redesigned** | One glance: your spend with a category donut, *where the money went*, and tappable blocks for Family, Saved, Cards, Regular and Trends |
| 🙋 **Only your spend** | Money sent home, add-on card spends and investments are kept apart, so Spent, per day, budgets and the notification show what *you* spent |
| 👪 **Family purposes** | Home, Saved for me (FD, jewellery chit), Gift, Medical, Add-on card, each with its own total |
| 📄 **Statement PDFs** | Import several card or bank statement PDFs at once; each sheet names its file. The statement's total due beats a stale SMS, and add-on card rows are marked apart |
| 🗂️ **Imported statements** | See every import and take one back out |
| 🌍 **Abroad** | Bank remittances count as investments by default; foreign card charges stay spend |
| 🧾 **Debug bundle** | More → Export debug bundle saves straight to Downloads (for bug reports; the data stays yours) |
