# The monkey head is not part of the open license

**Copyright © 2023-2026 Monkeyhouse LLC. All rights reserved.**

The BotMonkey monkey head is original artwork. The license in [LICENSE](LICENSE) covers the code. It does **not** cover the monkey head, in any size, color, line thickness or file format, wherever it appears in this repo, in the apps or on the Releases page.

## The name is free to use

**You may use the name "BotMonkey", including for your own version of the app, without asking.** This permission is in addition to whatever the code's license says about names. Only the monkey head picture is reserved.

## What you may do without asking

- Install and use BotMonkey, and share the official app unchanged.
- Keep an unchanged copy of this repo, including the copy GitHub makes when you press Fork.
- Build the app from this repo for yourself.
- Show the app, with its icon, in a review, a video or an article about it.

## What needs written permission first

- Sharing a changed version of the app that still has the monkey head.
- Using the monkey head for another app, product, shirt, sticker, logo or profile picture, sold or free.
- Changing the monkey head and sharing the result.

To ask, open an issue.

## Sharing your own version

You're welcome to share a changed version of the code. You can keep the name BotMonkey, but give it your own icon first:

1. Run `python3 tools/swap_icon.py`. It takes the monkey head out of every app file and puts in a plain speech bubble. To use your own shape, see the top of that file.
2. On a computer with Chrome, run `node tools/make-icons.js` in the `windows` folder. It redraws the Windows icons.
3. Change `applicationId` in `android/app/build.gradle.kts` and `appId` in `windows/package.json`, so your version installs beside BotMonkey instead of clashing with it. This is an ID inside the app, not the name people see.

## Where the monkey head is

- `docs/brand/monkeybot-28x-ears30/`
- `android/app/src/main/res/drawable/`: `ic_claude_bubble.xml`, `ic_claude_bubble_screen.xml`, `ic_claude_bubble_talk.xml`, `ic_claude_shortcut_fg.xml`, `ic_claude_spark.xml`, `ic_launcher_foreground.xml`
- `windows/assets/`: `monkeybot.svg`, `monkeybot-plain.svg`, `icon.png`, `tray.png`, `tray@1.5x.png`, `tray@2x.png`

If it turns up anywhere else, the same rules apply there.
