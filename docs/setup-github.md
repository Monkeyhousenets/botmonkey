# Set up with GitHub

**Claude can do most of this for you.** See [Set this up with Claude](../README.md#set-this-up-with-claude). This page is for doing it by hand.

Your shots go into a private GitHub repo that belongs to you. A comment there wakes Claude. You don't need a computer that is always on.

You need a free GitHub account, and a Claude plan with cloud sessions (Claude Code on the web).

## 1. Make a private inbox

1. Open [this filled-in page](https://github.com/new?name=botmonkey-inbox&visibility=private&description=Private+inbox+for+BotMonkey).
2. Check that **Private** is selected.
3. Turn on **Add a README**, then tap **Create repository**.

## 2. Give Claude the skill

In Claude Code, type:

```
/plugin install botmonkey --marketplace Monkeyhousenets/botmonkey
```

For cloud sessions, add it on the [plugins page](https://claude.ai/customize/plugins) instead. If you'd rather not use a plugin, copy the folder `plugin/skills/botmonkey` into `.claude/skills/` in the repo you work in.

## 3. Let Claude set up the doorbell

Start a cloud session that can use your `botmonkey-inbox` repo, and say:

> Set up BotMonkey with my botmonkey-inbox repo.

Claude opens a pull request called "BotMonkey doorbell" and starts watching it. **Keep that pull request open.** It is the bell the app rings. Claude tells you its number.

## 4. Make a key for the app

1. Open [this filled-in page](https://github.com/settings/personal-access-tokens/new?name=BotMonkey&description=Lets+the+BotMonkey+app+send+shots&expires_in=90&contents=write&pull_requests=write).
2. Under **Repository access**, choose **Only select repositories** and pick `botmonkey-inbox`.
3. Check that **Contents** and **Pull requests** both say **Read and write**.
4. Tap **Generate token** and copy it.

The key works for that one repo only, and stops after 90 days. When it does, make a new one the same way. Paste it only into the app, never into a chat.

## 5. Connect the app

Open BotMonkey, choose **GitHub**, and fill in:

- **Repo:** `your-name/botmonkey-inbox`
- **Pull request number:** the number Claude gave you
- **GitHub token:** the key you copied

Tap **Check connection**. Nothing is sent until it says it works.

## 6. Send a test shot

Hold the bubble, circle something, say a few words and tap **Send**. Claude should answer "Got your shot" and say what you circled.

## If it doesn't work

| What you see | Try this |
|---|---|
| The app can't connect | Read its sentence. It says which part is wrong. |
| The app sent it, but Claude is quiet | Say "look at my BotMonkey inbox." If Claude finds it, ask Claude to subscribe to the doorbell again. |
| A quick tap gets no answer | That's on purpose. A plain tap is saved, but it doesn't wake Claude, because taps can be accidents. Add words or a mark. |

## Clean up

Deleted files stay in a Git repo's history. To really clear your old shots, delete the whole repo and make a new one.
