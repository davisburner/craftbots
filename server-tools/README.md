# Akliz server file access

Lets Claude (or you) list, download and upload files on the Akliz Minecraft server over SFTP from this PC.
Uses the WinSCP that's already installed. Host, port (22), username and the server's key fingerprint
are in `akliz-config.json`.

## One-time setup: save your password (you do this, not Claude)

1. Open PowerShell (Start menu, type `PowerShell`, press Enter).
2. Paste this and press Enter:

   ```powershell
   & "C:\path\to\CraftBots\server-tools\Save-AklizPassword.ps1"
   ```

3. Type your Akliz panel password when asked (nothing shows while you type) and press Enter.
4. It then logs in and lists the server's top folder. If you see folders like `papermc`, it worked.

The password is saved in `akliz-credential.xml`, encrypted with your Windows login, so only your
Windows account on this PC can read it. It's gitignored. To change it, just run step 2 again.
To remove access, delete `akliz-credential.xml`.

## Commands

Run from this folder (`cd C:\path\to\CraftBots\server-tools`):

| What | Command |
|---|---|
| Check the login | `.\akliz.ps1 test` |
| List a folder | `.\akliz.ps1 list /papermc` |
| Download a file | `.\akliz.ps1 get /papermc/server.properties C:\Temp\` |
| Upload a file (changes the server) | `.\akliz.ps1 put .\MyPlugin.jar /papermc/plugins/` |
| Delete one file (changes the server) | `.\akliz.ps1 rm /papermc/plugins/OldPlugin.jar` |

Claude asks before any upload or change on the server. Restart the server from the Akliz panel
after adding a plugin.

## If something fails

- "No saved password yet": do the one-time setup above.
- "Authentication failed": the password is wrong; run the setup again.
- "Host key does not match": the server's key changed. Don't continue; check with Akliz first.
