# BotMonkey

### A monkey for your bots.

**Show Claude what you mean without leaving the app you're in.** BotMonkey is a small bubble that floats over your phone screen. Tap it to send Claude a screenshot. Hold it to draw on the picture and talk while you draw.

**Android only for now.** I use it every day on a Galaxy S23 Ultra, and it needs Android 12 or newer. There is no iPhone version. [See what it runs on](#what-it-runs-on).

It works best on a touchscreen, with a finger or a pen. A mouse works too. A Windows version is in the works.

| Tap to send your screen | Hold to draw and talk | Or just talk |
|---|---|---|
| ![The bubble floating over a list, ready to be tapped](docs/images/tap.jpg) | ![An item on the list circled in blue, with the spoken words shown below](docs/images/draw.jpg) | ![The bubble listening, with the spoken words in a box](docs/images/talk.jpg) |

## Set this up with Claude

Pick where your shots should go. Either way, Claude does the setup.

**GitHub** (you don't need a computer that stays on). **[Open Claude with this already typed](https://claude.ai/code?prompt=Set%20up%20BotMonkey%20for%20me.%20Follow%20https%3A%2F%2Fgithub.com%2FMonkeyhousenets%2Fbotmonkey%2Fblob%2Fmain%2FSETUP.md)**, or paste it into a new [Claude Code session](https://claude.ai/code) yourself:

```
Set up BotMonkey for me. Follow https://github.com/Monkeyhousenets/botmonkey/blob/main/SETUP.md
```

Run it in the cloud, not on one of your own computers. If Claude asks for a repository, choose **No repository**. If it asks you to connect GitHub, do that first.

**Your own server** (your shots stay on your computer). Paste this into Claude Code running on that server:

```
Set up BotMonkey on this server. Follow https://github.com/Monkeyhousenets/botmonkey/blob/main/SETUP.md
```

Claude makes your private inbox, starts watching it, and gives you one line to paste into the app. You do the parts only you can do:

1. **Install the app** from the [Releases page](https://github.com/Monkeyhousenets/botmonkey/releases/latest).
2. **Paste Claude's line** into it. The button says **Paste your agent's line**.
3. **Make a key on GitHub** and paste it into the app, never into a chat. The app shows you which repo to pick. You can skip this if you use your own server.
4. **Send a test shot.** Claude should answer "Got your shot."

*If you are an agent asked to set this up, follow [SETUP.md](SETUP.md).*

## Why I made it

I'm not a coder. I run a small business that builds treenets, and I make my own tools with Claude. I kept looking at something on my screen and trying to describe it in words.

The main thing I love about it is that I don't have to leave the app I'm working in to give Claude information. I can pull up the editor, or just send a message, straight from where I am. There's no switching apps.

What especially makes it work is Claude's voice mode. I talk with Claude about the app I'm building while I'm using that app. I send a shot over, Claude confirms it got it, and we keep talking. I never have to stop and switch.

I now use BotMonkey instead of typing comments on the pages Claude makes for me in the Claude app. Sometimes it's just easier to circle the thing, draw an arrow and say what I want.

## Wake a whole Claude project

If you use a project in Claude Code, your shots can wake the project instead of a single chat. That's how I use it. I send a shot from whatever I'm doing, the project says it got it, and the work goes to the right thread.

```mermaid
flowchart TD
    A["You send a shot"] --> B["Your private inbox"]
    B --> C["One thread wakes up and reads it"]
    C --> D["The project chat says: Got your shot"]
    D --> E["The thread that owns that work does it"]
```

Paste this into your project's chat:

```
Set up BotMonkey for this project. Follow https://github.com/Monkeyhousenets/botmonkey/blob/main/SETUP.md
```

This uses the GitHub way of setting up. If you already have an inbox, Claude can move it to the project, and the app stays as it is. The steps Claude follows are in [SETUP.md](SETUP.md#connect-a-claude-project).

## What it does

- **Screenshot:** tap the bubble and the screen goes to Claude.
- **Mark up:** hold the bubble to draw, highlight, point with arrows, zoom in and crop.
- **Talk:** speak while you draw. Your phone turns the speech into text, so the sound never leaves it.
- **Photo:** send a photo of something in the real world.
- **Just words:** talk without sending a picture. Tap to start and tap to send, or hold while you talk and let go.

## What Claude does with it

The repo comes with a skill, which is a set of instructions for Claude. With it, Claude:

1. shows you the shot it got and says what it saw,
2. answers it, does it, or sends it to the right thread,
3. tells you when it's done.

Claude treats a question as a question. It doesn't start building because you asked how something works.

## Best with voice mode

1. Start a voice conversation with Claude, then open the app you're working on.
2. Talk about what you see. When words aren't enough, tap or hold the bubble to send a shot.
3. Claude says it got the shot, and you keep talking.

## Using a different agent

I typically work with Claude, but there's no reason this can't work with any agent you use. Your shots are ordinary pictures and text files in an inbox you own. Your agent needs to be able to open that inbox, and to notice when something new arrives.

The setup screen has a button for Claude and one for Codex. The setup guide and the skill are written for Claude, and that's the only agent I've tried. Another agent may not notice new shots by itself, so you might have to say "Look at my BotMonkey inbox." If you get it working with another one, please open an issue and tell me how. The [server guide](docs/setup-server.md#using-another-agent) is the easier starting point.

## What you need

- An Android phone with a touchscreen, Android 12 or newer and a 64-bit ARM chip, which most phones have. A finger, a pen or a mouse all work.
- A paid Claude plan that includes cloud sessions, or another agent you connect yourself
- A free GitHub account, or a computer that is always on

## What your phone will ask

- **To install it:** BotMonkey isn't in the Play Store, so Android asks whether your browser may install apps. Google Play Protect may also say that it doesn't know the app.
- **To see your screen:** Android asks when you turn the bubble on. On Android 15 and newer, locking the phone ends screen sharing, so your next screenshot asks again.
- **To write down what you say:** the speech model is a one-time download of about 114 MB, on Wi-Fi only. After that, your voice stays on the phone.

## Pick how it hears you

You can choose the speech model on the app's main screen, under **Speech engine**. They all run on your phone. My favorite so far is **Streaming + Parakeet**: the words show up while I'm still talking, then Parakeet fixes the mistakes when I pause.

| Model | Download | What it's like |
|---|---|---|
| **Streaming + Parakeet** (my pick) | About 776 MB | Words appear while you talk, then get corrected |
| **Streaming** (the app starts with this) | About 114 MB | Words appear while you talk, with more mistakes |
| **Parakeet** | About 662 MB | Most accurate, but the words come after you pause |
| **Moonshine** | About 142 MB | Smaller and faster than Parakeet |

Streaming + Parakeet runs two models at once, so it uses about 1.2 GB of memory while you talk. If your phone struggles with it, go back to Streaming. The models are for English.

## What it runs on

| Device | Status |
|---|---|
| Galaxy S23 Ultra | Works. This is the phone I use. |
| Other Android phones, Android 12 or newer | Should work, but I haven't tried them. |
| Windows | Not ready to download. The code is here and takes, marks up and sends screenshots, but it has no setup screen yet, so you can't choose where they go. |
| Mac | Not built yet. The Windows app is a good starting point. |
| Linux | Not built yet. |
| iPhone and iPad | Not built. Apple doesn't let an app float a bubble over other apps, so it would need a different design. |

I'd like this to work in more places. If you try it on another device, please open an issue and tell me what happened.

## Other ways to set it up

Claude picks one of these for you. You can also follow a guide yourself.

| | GitHub | Your own computer |
|---|---|---|
| Where your shots go | Your own private GitHub repo | A folder on your computer |
| What you need | A free GitHub account | A computer that is always on, Claude Code running on it, and an `https://` address your phone can open (a private network, your own domain or a tunnel) |
| Tried so far | Yes, with a real phone | The parts are tested, but the whole setup is new. Please tell me how it goes. |
| Best if | You want it working soon | You want pictures to stay on your computer until Claude looks |
| By hand | [GitHub guide](docs/setup-github.md) | [Server guide](docs/setup-server.md) |

## Good to know

- **A screenshot shows everything on your screen.** Check for passwords, messages and other people's details before you send one.
- Your shots go to your own private repo or your own server. I never see them.
- Each shot Claude works on uses some of your Claude plan.
- Once a shot is in a GitHub repo, it stays in that repo's history even if you delete the file.

## Help and ideas

Open an issue to report a problem or share an idea. Issues are public, so please don't attach private screenshots. This is a side project, so I may be slow to answer.

## Credits and license

The code is free to use and change under the [MIT license](LICENSE). **The monkey head belongs to Monkeyhouse LLC, and all rights to it are reserved.** The art isn't part of that license. If you share your own version, you can call it BotMonkey too, but give it your own icon. [ART-LICENSE.md](ART-LICENSE.md) explains how. The speech models and tools have their own licenses, listed in [THIRD-PARTY-NOTICES](THIRD-PARTY-NOTICES.md). The Parakeet speech model is by NVIDIA (CC BY 4.0).

BotMonkey is an independent project. It is not made or endorsed by Anthropic.
