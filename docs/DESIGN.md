# How the numbers work

The app stores raw bank SMS, imported statement rows and the owner's edits. Everything shown is worked out from those each time, by plain Kotlin in `core/`.

## Whose money

| Kind | Counted as | Where it shows |
|---|---|---|
| Own spending (`SpendView.mine`) | Spends and subscriptions, less refunds, paybacks and other people's shares | Home, notification, widget, every comparison |
| Family (`SpendView.family`) | Payments filed *For family* (and the older Family categories) | Beside own spending; its own pages |
| Investments | SIPs, lump sums, *Family · Saved for me* | Month → Saved |
| Moved money | Card bills, transfers between own accounts, loans | Nowhere in spend |

- A year's total is own + family. The two are never mixed in one bar or list.
- **Every comparison, average, pace line, forecast, budget and habit uses own spending only.** A big transfer home says nothing about spending more or less than last month.
- A running month or year is compared with the same days of the one before.
- The forecast adds rent, bills and subscriptions once, and spreads only everyday spending over the days left.
- The savings rate does take family money off, because it isn't saved.

## Left this month and Coming up

Two answers that are never mixed (`core/Outlook.kt`):

- **Left** = usual month − spent so far − own bills still to come. The usual month is the middle one of the last six finished months of own spending; a budget replaces it.
- **Keep in the bank** = card bills, rent, SIPs and subscriptions due before the next salary. Charges on a card are listed but not added: they are paid with that card's bill.
- A card bill is never taken off *Left*: its purchases were counted the day they were made.
- A monthly payment is expected on its usual day, dropped a week after it, and counts as paid up to ten days early.
- A card with money used but no recent bill amount is named, never guessed.

## Weekly recap

Monday to Sunday (`WeekRecaps`). The total is everyday own spending; rent, bills, subscriptions, family and investments are listed apart. A running week is compared with the same days of the one before; a usual week is the middle one of the eight before it.

## Family

Filing a payment *For family* asks two questions, and the answer is saved as an ordinary tag. No separate list has to be kept.

| Picked | Tag | Shown under |
|---|---|---|
| Home, things for home | `family-home` | Home → Home things |
| Home, jewellery | `family-jewellery` | Home → Jewellery |
| Brother, card | `brother-card` | Brother → Card |
| Wife, gift | `gift-for-wife` | Wife → Gifts |
| Someone else (Paula), college | `for-paula-college` | Paula → College |

- `SpendView.familyTag` writes the tag and `SpendView.place` reads it back; a test checks they agree.
- A tag the app doesn't know shows as itself under Home.
- People and lines are in a fixed order, never ranked by amount, and have no percentages.

## Pages under Your year

`ui/YearPages.kt` draws every page from one value, `Look` (year, month, category, tag, shop, or family block). Opening something narrows the `Look`; back undoes one step. Month opens the same pages for one month.

- Each page: one big number, the months as bars, what it was.
- At most six lines; the rest is *Others*, which opens into the next ones. Lines always add up to the number above them.

## Colour as a feeling

- `Heat` (0 to 1) blends mint into soft orange into soft red: today against its share of what is left, a day against a usual day, a month against a usual month. Rent and bills don't warm a day.
- It is never explained on screen and never the only sign: the amounts and bar heights say the same thing.
- `mood()` is for fills, `moodInk()` for text and lines (darker in the light theme).
- Home is for spending. Backup and setup reminders live in More.

## Few choices

- About two buttons or switches a page, and never two for the same job. One short line of status, no paragraphs.
- Show a fix or a technical step only when there is something to fix.
- Row subtitles fit on one line: shorten the words rather than cut them.

## Fitting the screen

- `tightWidth()` is true when the screen is narrow for the text size in use: tiles go one a row, title buttons move under the title, tabs share the width.
- One-line amounts use `autoSize = fitting(style)`. Never let an amount be cut: "₹25,5" reads as a real number.
- Content is at most 640dp wide, centred. The activity handles rotation and text size changes itself.
- Try 320dp at 1.3× text, 360dp, landscape and a tablet before calling a screen done.

## Adding things

- **A bank layout:** a reader in `core/SmsReader.kt` with a test using made-up numbers; raise `ParseCache.PARSER_VERSION`.
- **A category:** `CATEGORIES` in `ui/AppRoot.kt` and a colour in `ui/Theme.kt`.
- **A sheet or page:** a case in `Sheet` or `Page` (`ui/AppController.kt`), drawn in `SheetHost` or `PageHost`.
- **Never** put real names, account endings or SMS in code or tests.
