# Set up with your own computer

**Claude can do most of this for you.** See [Set this up with Claude](../README.md#set-this-up-with-claude). This page is for doing it by hand.

Your shots go into a folder on a computer that stays on. Claude Code runs on that same computer, sees each new shot and opens it.

These steps are for Linux. You need Python 3.10 or newer, `ffmpeg`, [Claude Code](https://code.claude.com/docs), and an `https://` address for this computer that your phone can open. Step 2 shows a few ways to get one.

## 1. Start the inbox

```bash
git clone https://github.com/Monkeyhousenets/botmonkey ~/botmonkey
python3 ~/botmonkey/server/inbox.py
```

The first time, it makes your key and says where it put it. It should end with "BotMonkey inbox listening on 127.0.0.1:8930". Press Ctrl+C to stop it, then make it start with the computer:

```bash
mkdir -p ~/.config/systemd/user
cp ~/botmonkey/server/botmonkey-inbox.service ~/.config/systemd/user/
systemctl --user enable --now botmonkey-inbox
sudo loginctl enable-linger $USER
```

If something else on the computer already uses port 8930, pick a free one: add `Environment=SCREENS_PORT=8931` under `[Service]` in the service file, and use that number in step 2.

## 2. Give it an address

The inbox needs an `https://` address that your phone can open. Use whatever you already have. The app doesn't care which one it is.

| You have | Use | Who can reach it |
|---|---|---|
| A private network on this computer and your phone | A, or your own network's way | Only your devices |
| A web server and a domain | B | Anyone can reach the address, but uploads need your key |
| A domain, but no open ports | C | Anyone can reach the address, but uploads need your key |
| None of these | [GitHub](setup-github.md), which needs no address, or set up A | |

With B and C, the address is on the internet. The inbox only takes shots in. It has no page that shows them or hands them back. Still, choose A if you can.

**A. A private network.** With [Tailscale](https://tailscale.com/kb/1312/serve), this prints the address:

```bash
tailscale serve status
tailscale serve --bg 8930
```

If the first command shows that something is already being served, the second one would take its place. Give BotMonkey its own port instead, such as `tailscale serve --bg --https=8930 8930`. The address then ends in `:8930`.

Another private network, such as WireGuard, works too if you give the inbox a name with a real certificate.

**B. Your own web server.** With [Caddy](https://caddyserver.com/docs/quick-starts/reverse-proxy), add this to your Caddyfile. Caddy gets the certificate for you:

```
shots.example.com {
    reverse_proxy 127.0.0.1:8930
}
```

nginx and others work the same way. Let them accept uploads of at least 8 MB.

**C. A tunnel.** With [Cloudflare Tunnel](https://developers.cloudflare.com/tunnel/), send a name on your domain to `http://localhost:8930`. Don't use a quick `trycloudflare.com` address, because it changes each time it starts.

Whichever you choose:

- The app doesn't accept plain `http://` or a certificate you signed yourself.
- Don't put a sign-in page in front of it. The app can't get past one.

To check, turn off Wi-Fi on your phone and open the address with `/health` on the end. It should say `ok`.

## 3. Connect the app

Run this with your own address:

```bash
python3 ~/botmonkey/server/inbox.py --pair https://YOUR-ADDRESS
```

It prints one line that works once, for 10 minutes. Copy it to your phone, open BotMonkey and tap **Paste your agent's line**. The app trades it for your key.

You can also choose **Set it up by hand**, then **My own server**, and fill in:

- **Address:** the `https://` address from step 2
- **Key:** what `cat ~/.config/botmonkey/key` prints

Tap **Check connection**.

## 4. Give Claude the skill

Start `claude` on the same computer, in the folder you work in, and type:

```
/plugin install botmonkey --marketplace Monkeyhousenets/botmonkey
```

Then say:

> Watch my BotMonkey inbox.

Claude runs `wait_for_shot.py` in the background. It ends when something arrives, and that wakes Claude. Keep this session open. [Remote Control](https://code.claude.com/docs/en/remote-control) lets you talk to it from your phone.

## 5. Send a test shot

Hold the bubble, circle something, say a few words and tap **Send**. Claude should answer "Got your shot" and say what you circled.

## Settings

Set these in the service file as `Environment=NAME=value`.

| Name | What it does | Normally |
|---|---|---|
| `SCREENS_KEEP` | How many screenshots to keep. Photos and words are never deleted for you. | 50 |
| `SCREENS_DIR` | Where shots are kept. If you change it, start Claude with the same setting. | `~/.local/share/botmonkey/shots` |
| `SCREENS_PORT` | The port | 8930 |

## Using another agent

Shots are ordinary files, so any agent that can open pictures on this computer can use them. `wait_for_shot.py` prints each new item as one line of JSON and ends. `wait_for_shot.py --done <stamp>` marks it handled.
