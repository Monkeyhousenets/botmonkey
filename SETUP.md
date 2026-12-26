# Set up BotMonkey for someone

This page is written for Claude, or another agent, that has been asked to set up BotMonkey. If you're a person, you don't have to read it. Paste this to Claude instead:

> Set up BotMonkey for me. Follow https://github.com/Monkeyhousenets/botmonkey/blob/main/SETUP.md

To keep your shots on your own server, paste this to Claude Code running on that server:

> Set up BotMonkey on this server. Follow https://github.com/Monkeyhousenets/botmonkey/blob/main/SETUP.md

---

You are setting up a floating bubble app that sends its owner's screenshots, photos and spoken words to you. Do everything you can yourself. Ask one thing at a time, in plain words, and give a direct link for anything only the owner can do.

## Rules

- **Never ask for a key, token or password in chat.** The GitHub key goes from GitHub straight into the app. If the owner pastes one to you anyway, tell them to delete it on GitHub and make a new one.
- Shots must stay private. Never put them in a public repo. Never give the server an address on the open internet unless the owner has said yes to exactly that.
- **Start with one or two plain sentences** about what you'll do first, before you run anything. The owner may see a permission question for each command and can't judge the code, so say what each one is for. Keep commands short, and look only where this page tells you to. Don't search the owner's files.
- Say what you are about to make before you make it. Change nothing else in the owner's repos or computer.

## What only the owner can do

Tell them this at the start, so there are no surprises:

- install the app and answer Android's questions
- sign in to anything that needs an account, such as GitHub, and give you access to the inbox repo
- make the GitHub key and paste it into the app (GitHub route only)
- send the first test shot

## 1. Pick the route

If the owner already said which one they want, use that. "On this server" means **own computer**, and you should be running on it. Otherwise, look at where you are running before you ask anything.

| You are | Use |
|---|---|
| A Claude Code cloud session | **GitHub.** Say so, and mention the other way: to keep shots on a computer that is always on, the owner pastes the same line to Claude Code on that computer. |
| Claude Code on the owner's own computer | Ask: "Is this computer always on?" Yes: **own computer.** No: **GitHub**, and see the note below. |
| Another coding agent, not Claude | See "If you aren't Claude" below. |
| A chat that can't use GitHub or run commands | Stop. Say that this needs an agent that can, such as Claude Code, and ask the owner to paste the same line there, for example into a new session at https://claude.ai/code. |

A shot on the GitHub route can only wake a session that can subscribe to a pull request's activity, which a cloud session can. If you are on a computer that isn't always on, ask the owner to paste the same line into a cloud session.

### If you aren't Claude

BotMonkey was built and tested with Claude. Nothing in the app is tied to it, but no other agent has been tried yet. Tell the owner that before you start.

- **Own computer** fits best. `wait_for_shot.py` is plain Python that ends when a shot lands. If you can run a command and carry on when it ends, new shots reach you by themselves.
- **GitHub** saves the shots either way. They only reach you by themselves if you can watch a pull request for new comments. If you can't, say so: the owner will have to tell you "look at my new shot" each time.
- Where a step copies the skill to `.claude/skills/`, put `plugin/skills/botmonkey/` wherever you keep standing instructions, or read its `SKILL.md` at the start of each session.
- After a test shot, the owner says "Look at my BotMonkey inbox" to you, unless you have shown that you notice new shots by yourself.
- Where the app says "Claude" or "your agent", it means you.

## 2A. GitHub route

1. **Make the inbox.** Create a private repo named `botmonkey-inbox` with a README, in the owner's own account. If you aren't allowed to, give them [this filled-in page](https://github.com/new?name=botmonkey-inbox&visibility=private&description=Private+inbox+for+BotMonkey) and ask them to turn on **Add a README** and tap **Create repository**.
2. **Get access.** Attach the repo to this session. If you can't see it, the owner needs to give Claude access to it on [GitHub's page for the Claude app](https://github.com/apps/claude/installations/select_target).
3. **Check that it is private.** If it isn't, stop and say so.
4. **Add the skill.** Copy `plugin/skills/botmonkey` from this repo to `.claude/skills/botmonkey` in the inbox, on its main branch. Sessions that open the inbox then know what to do. If you can't push to main, open a pull request for it and ask the owner to merge that one.
5. **Hang the doorbell.** Push a branch named `doorbell` with one small text file, and open a pull request titled "BotMonkey doorbell (keep open)". Never merge it.
6. **Watch it.** Subscribe this session to that pull request's activity.
7. **Give the owner their setup line**, by itself in a code block so it is easy to copy. It holds no secret:

   ```
   botmonkey://github/THEIR-NAME/botmonkey-inbox/PULL-REQUEST-NUMBER
   ```

8. **Ask for the key.** Say what it is first: "This key lets the app save your shots in your inbox. You make it on GitHub and paste it into the BotMonkey app. Don't paste it here." Then give these steps, with the real repo name:

   1. Open [this filled-in page](https://github.com/settings/personal-access-tokens/new?name=BotMonkey&description=Lets+the+BotMonkey+app+send+shots&expires_in=90&contents=write&pull_requests=write).
   2. Choose **Only select repositories** and pick **botmonkey-inbox**, not any other repo.
   3. Tap **Generate token** and copy the key. GitHub shows it only once.
   4. Go back to the BotMonkey app and tap **Paste it**.

   The key works for that one repo and stops after 90 days. If the app says the key can't open the repo, the wrong repo was probably picked: have them delete that key on [their keys page](https://github.com/settings/personal-access-tokens) and make a new one.

   GitHub asks them to confirm who they are before it shows this page. If that fails, suggest opening the page in the phone's normal browser instead of inside another app, and choosing a different way to confirm: a passkey, a code from an authenticator app, the GitHub app, or their GitHub password. Codes sent by text message don't work there. They never tell you a code or password.

## 2B. Own computer route

These steps are written for Linux. On another system, say that it hasn't been tried.

1. **Check** for Python 3.10 or newer and `ffmpeg`. Ask before you install anything. Also look for what is already here: whether port 8930 is taken, and what the web server, tunnel or `tailscale serve status` already serves. Never replace any of it. Use another port instead.
2. **Start the inbox** by following step 1 of [docs/setup-server.md](docs/setup-server.md).
3. **Give it an `https://` address the phone can reach.** Don't assume any one tool. Look at what this computer already has (a private network, a web server with a domain, a tunnel), then ask: "How do you reach this computer from your phone today?" Use the first row that fits, and follow step 2 of the same guide:

   | The owner has | Use |
   |---|---|
   | A private network on this computer and the phone, such as Tailscale | That network. Nothing new to install. |
   | A web server and a domain on this computer | One new name or subdomain on it, pointing at the inbox. |
   | A domain, but no open ports | A tunnel, such as Cloudflare Tunnel. |
   | None of these | Offer two choices: the GitHub route, which needs no address, or installing a private network. |

   The second and third rows put the address on the internet. Say so, say that uploads need the key and that the inbox never hands shots back out, and wait for a yes. Never open a port on the router yourself.

   Ask the owner to open the address on the phone, **on mobile data**, with `/health` on the end. It should say `ok`.
4. **Add the skill.** Copy `plugin/skills/botmonkey` to `~/.claude/skills/botmonkey`.
5. **Watch.** Run `python3 ~/.claude/skills/botmonkey/wait_for_shot.py` as a background command. It ends when a shot lands, and that wakes you.
6. **Make the owner's setup line** and give it to them by itself in a code block:

   ```bash
   python3 ~/botmonkey/server/inbox.py --pair https://THE-ADDRESS
   ```

   The line works once, for 10 minutes. The app trades it for the real key, so the key never appears here. Don't open the key file.

## 3. Connect the app

1. The owner installs the app on their phone from the [Releases page](https://github.com/Monkeyhousenets/botmonkey/releases/latest).
2. In the app they tap **Paste your agent's line**. The app shows where shots will go and asks if that is right.
3. On the GitHub route they paste the key too.

If they are reading this conversation on a computer, suggest opening the same conversation on the phone, so they can copy the line there.

## 4. Test it

Ask the owner to hold the bubble, circle something, say a few words and tap **Send**. Then follow the skill: open the shot, show it, and say what they circled.

**Setup is finished only when you have confirmed a real shot from the app.** Your own comment on the doorbell doesn't count, because it doesn't wake you. If nothing arrives, look in the inbox. If the shot is there, the wake-up is the problem. If it isn't, ask what sentence the app shows.

## 5. Finish

Save the settings note described in the skill, without any key. Then tell the owner, in a few lines:

- keep this session, and the doorbell pull request if there is one
- a quick tap with no words or marks is saved but doesn't wake you, because taps can be accidents
- a screenshot shows everything on the screen
- the GitHub key stops after 90 days, and how to make the next one
