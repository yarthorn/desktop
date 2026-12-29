<p align="center"><img src="docs/cover.png" alt="Yarthorn for Windows in the light and dark theme"></p>

<p align="center">
<a href="https://github.com/yarthorn/desktop/releases/latest"><img src="docs/download.svg" height="58" alt="Download for Windows"></a>
</p>

<p align="center">
<a href="https://github.com/yarthorn/android">Android version</a> · <a href="#before-you-rely-on-it">What to know first</a> · <a href="#building">Build it yourself</a>
</p>

---

Yarthorn is a messenger for XMPP: any server, no phone number. You can create an account right in the app. This is the desktop version. It is written in Kotlin, there is no browser inside.

<p align="center"><img src="docs/both.png" alt="The same chat on the computer and on the phone"></p>

### Phone and computer together

Sign in with the same account and both get every new message, encrypted separately for each device. To bring the old chats over, make a backup on the phone and open the file here.

<table>
<tr>
<td width="33%" valign="top"><h4>Encryption</h4>OMEMO in private chats, groups and files. In a group you see who can't read your message.</td>
<td width="33%" valign="top"><h4>Calls</h4>Audio, video and screen sharing, with the phone app and with each other.</td>
<td width="33%" valign="top"><h4>Notifications</h4>Own popups in the corner, answer right there. The tray icon shows the unread count.</td>
</tr>
<tr>
<td width="33%" valign="top"><h4>Lock</h4>A code or Windows Hello. Locks by itself after a while or together with Windows.</td>
<td width="33%" valign="top"><h4>From Gajim</h4>Brings in the account, history and encryption keys. No starting over.</td>
<td width="33%" valign="top"><h4>Your history</h4>Search across all chats. Export any of them to HTML or keep an encrypted backup.</td>
</tr>
</table>

<p align="center"><img src="docs/dark.png" alt="Dark theme"></p>

### Strangers

Messages, calls and group invitations from people you don't know go to Requests. Until you accept, they can't see if you are online or have read the message, and their calls don't ring. Blocking works on all your devices.

### Keyboard

<table>
<tr><td valign="top" nowrap><kbd>Ctrl</kbd> <kbd>F</kbd></td><td>search in this chat</td></tr>
<tr><td valign="top" nowrap><kbd>Ctrl</kbd> <kbd>Shift</kbd> <kbd>F</kbd></td><td>search everywhere</td></tr>
<tr><td valign="top" nowrap><kbd>Ctrl</kbd> <kbd>N</kbd></td><td>new chat</td></tr>
<tr><td valign="top" nowrap><kbd>Ctrl</kbd> <kbd>Tab</kbd></td><td>next chat</td></tr>
<tr><td valign="top" nowrap><kbd>Ctrl</kbd> <kbd>L</kbd></td><td>lock</td></tr>
<tr><td valign="top" nowrap><kbd>↑</kbd></td><td>edit your last message</td></tr>
</table>

## Installing

Take the `.msi` from [Releases](https://github.com/yarthorn/desktop/releases/latest). Windows 10 or 11, admin rights are not needed.

The installer is not signed with a paid certificate, so Windows may show a blue "Windows protected your PC" window. Click **More info**, then **Run anyway**.

Your data is in `%APPDATA%\Yarthorn`. Uninstalling leaves it there, delete the folder by hand if you want it gone.

### Linux

A test build, checked on Ubuntu 24.04. Take the `.tar.gz` from [Releases](https://github.com/yarthorn/desktop/releases/latest), Java is inside:

```
tar xzf yarthorn-*-linux-x64.tar.gz
./Yarthorn/bin/Yarthorn
```

`./Yarthorn/add-to-menu.sh` adds it to the applications menu. You need a 64-bit Intel or AMD computer and glibc 2.35 or newer. Your data is in `~/.yarthorn`.

## Before you rely on it

The app is new. Things to keep in mind:

<table>
<tr><td valign="top" nowrap><b>Audit</b></td><td>Nobody has checked the code independently.</td></tr>
<tr><td valign="top" nowrap><b>New keys</b></td><td>You see a notice when a contact gets a new device, but messages are not held back. A new device on your own account is not announced yet.</td></tr>
<tr><td valign="top" nowrap><b>On disk</b></td><td>Messages and keys are not encrypted by the app, the lock only hides the window. The password is protected by Windows, and on Linux it is in the system password store. If there is no store, it stays in a file and the app says so.</td></tr>
<tr><td valign="top" nowrap><b>Your IP</b></td><td>Calls are direct, so the other side can see it. If your server has no STUN, Google's public one is used. The daily check for a new version goes to GitHub, you can turn it off in Settings, About. The sign-up form loads its server list from yarthorn.github.io, also on GitHub.</td></tr>
<tr><td valign="top" nowrap><b>Gajim</b></td><td>After importing its keys, don't use both on the same account, encryption will break.</td></tr>
</table>

## Building

You need a full JDK 17 or newer. The one inside Android Studio has no `jpackage`.

```
gradlew run
gradlew packageMsi
```

The installer lands in `build\compose\binaries\main\msi`.

On Linux, `./gradlew linuxArchive` makes a `.tar.gz` with Java inside, in `build/linux`. Set `YARTHORN_JDK` to a Temurin 21 folder: the Java from your distribution pulls in its own libraries.

## Found a bug?

[Open an issue](https://github.com/yarthorn/desktop/issues) with the version and what you were doing. `yarthorn.log` from the data folder helps, but remove real addresses first.

## License

[GPLv3](LICENSE). Built on [Smack](https://github.com/igniterealtime/Smack), libsignal, WebRTC, FFmpeg (LGPL build) and Compose Multiplatform. The font is Roboto (OFL).
