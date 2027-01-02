# Testing Showtime

Thank you for helping. Showtime is a video player for head units, the Android screens built into cars. This is a test version. So far it has only been tried on a computer, never on a real head unit. What you see on your unit is what we need to know.

**New in 0.1.1-test:** many films that did not play before, such as old `.wmv` films, now play. For these, Showtime has a second player inside, called VLC. It starts by itself. You do not have to install or choose anything.

You need no technical knowledge. Follow the steps, and tell us where something else happens than what is written here.

- **Time:** a little over an hour and a half for everything.
- **Only have 20 minutes?** Do only the steps with a ★. They matter most on a real unit: smooth picture, sound, an old `.wmv` film, pulling the drive out and back in, carrying on after the ignition was off, button size, day and night, and right-hand drive.

## 1. Get the app onto your unit

Your unit needs **Android 10 or newer**. Look in the unit's own settings, under "About", "About device" or "System".

1. **Remove an older Showtime first**, if there is one. Android may refuse to put this version over an older one, because the two can be signed with different keys. Removing it also removes the places you had reached in your films, your Up next list and your settings. Your films stay.
2. Get the app from the [releases page](https://github.com/DevWael/showtime/releases), or from whoever sent you this guide. There are three files. You need only one:
   - **Showtime-0.1.1-test-arm64-v8a.apk** is right for most units. Try this one first.
   - **Showtime-0.1.1-test-armeabi-v7a.apk** is for units with an older or simpler processor.
   - **Showtime-0.1.1-test-x86_64.apk** is hardly ever the right one.

   You need no account and no sign-in to download it. If the unit has a browser, you can download it there. If not, use a computer and copy the file to a USB drive. Copy the `armeabi-v7a` file too, in case you need it.
3. Open the file on the unit. Use its file manager, often called "Files", "File manager" or "My files".
4. Android asks if you allow installing apps from this source. Allow it. The name of this setting differs per unit.
5. Android or Play Protect may warn that it does not know this app. That is normal for a test version which is not from a shop. Only go on if you got the file from one of those two places.
6. Tap **Install**. If Android says that the app is **not installed**, or **not compatible** with your unit, it is probably the wrong file. Take the one with `armeabi-v7a` in its name.

The first time you open Showtime, you see its name for a moment, and then a drive-in cinema sign that says **Bring your own films**.

## 2. Put these on a USB drive

Use your own files. We do not supply any. **Use copies, not your only ones.** You will pull the drive out while a film plays, and you will delete one film for real.

| | What | Why |
|---|---|---|
| **A** | An ordinary film or clip, `.mp4`, 10 minutes or longer | To see if picture and sound are good |
| **B** | A film ending in `.mkv`, with chapters and two sound tracks (such as two languages) | Chapters and sound tracks |
| **C** | A film with a subtitle file beside it. Both have the same name: `Holiday.mp4` and `Holiday.srt` | Subtitles, and searching for what people say |
| **D** | A folder called `Shorts` with 4 short films in it, a few minutes each | Sorting, playing one after another |
| **E** | A long film, two hours or more | Large files |
| **F** | An old film ending in `.wmv`, 5 minutes or longer | To try VLC, the second player inside Showtime |
| **G** | A copy of any short film, called `delete-me.mp4` | You delete this one at the end |
| **H** | Only if you like: a broken film. Start copying a large film to the drive, and pull the drive out of the computer halfway. Do this before you put the others on it | It should not upset the app |

Put A, B, C, E, F, G and H straight on the drive, not in a folder. It is fine if you miss one. Skip its steps.

If your computer hides the ending of file names, such as `.mp4`, do not type it. Then `delete-me` is enough.

**Which kind of drive?** A drive has a "format". You see it on a computer when you choose to format the drive. Formatting erases everything on it.

- **FAT32** is the safest choice. Nearly every unit can read it. One file can be 4 GB at most, so a very large film does not fit.
- **exFAT** takes larger files, but not every unit can read it.
- **NTFS** is often not read at all.

One drive is enough.

## 3. Before you start

- **Park the car. Never test as the driver while you are moving.** Showtime does not block video while the car moves.
- A long test can drain the battery. Never run the engine in a closed garage.
- Put the sound at a normal level.
- Plug in the drive with your films. Give the unit half a minute to notice it.

## 4. What to try

Go from top to bottom. Each step starts where the one before it ended. If you do only the ★ steps, each of them says where to begin.

If something goes wrong, note the number and go on. If you get lost, go to **Home**.

- **While a film plays, its buttons slide away after 5 seconds.** Tap the film once to bring them back.
- **To leave a film,** tap the arrow at the top that points back. Do this whenever a step sends you to another page.
- **Small screens** show some buttons as a picture without the word.
- **Showtime tidies up names.** `my_film_1080p.mp4` is shown as "My film". A film named by a phone or camera is shown with its date.

### Starting for the first time

| Step | Do this | This should happen |
|---|---|---|
| 1 ★ | Open **Showtime**. | The sign **Bring your own films** comes up, with the button **Use videos on the USB drive**. If it names an SD card while you plugged in a USB drive, or only this tablet, tell us. |
| 2 ★ | Tap that button, then **Allow videos**. Say yes to Android's question. If it offers a choice, allow all videos. | **Finding your videos**, with the number found so far. Then Home opens by itself. This can be over in a moment, or take two minutes. If the app asks you to **Show us your videos**, tap **Choose folder**, then **Use this folder**, and say yes if Android asks again. Tell us it asked. |

### Home

| Step | Do this | This should happen |
|---|---|---|
| 3 | Look at Home. Tap nothing. | One large film with a **Play** button, and a row of smaller ones below. They get their pictures one by one. Films F and H may stay without one. |
| 4 ★ | Tap every word in the menu at the side, one after another: **Library**, **Up next**, **Search**, **Settings**, **Home**. | Each opens at the first tap. The buttons are large enough to hit without aiming. |

### Library

| Step | Do this | This should happen |
|---|---|---|
| 5 | Tap **Library**, then **USB drive** at the top if it is not lit. | Your films with pictures and lengths. The folder `Shorts` comes first. |
| 6 | Tap the large arrow down beside the films. No arrows? Then they all fit on your screen. Skip this step. | The next films slide in. The numbers between the arrows change. |
| 7 | Tap the button at the top, at the far end from **USB drive**. It says **Newest**, or shows three lines on a small screen. Choose **Name, A to Z**. | The films stand in order of the alphabet. Folders stay in front. |
| 8 | Tap the folder `Shorts` twice, as quickly as you can. | The folder opens, and the second tap does nothing. You see a list of its films. One is shown large. |

### The page of a film

| Step | Do this | This should happen |
|---|---|---|
| 9 | Tap **Details**. On a small screen it is a round **i**. | A page with the film's length, where it is stored and the name of its file. |
| 10 | Tap **Add to Up next**. | **Added. Plays next** under the title. **Up next** in the menu shows a 1. |

### Playing a film

| Step | Do this | This should happen |
|---|---|---|
| 11 ★ | Tap **Library** and find film A. Tap its picture. Watch for a full minute. | The film plays smoothly and as large as your screen allows. Black bands are fine. Lips and voices match. |
| 12 | Touch nothing for 5 seconds. Then tap the film once. | The buttons slide away by themselves. Your tap brings them back. |
| 13 ★ | While a film plays, tap the round **30** arrow twice, quickly. If you do not see it, tap the film first. | The film jumps ahead one minute. You see **+30**, then **+60**. Both taps were easy to hit. |
| 14 | Tap the red button to pause. Then tap it again. | The film stops and gets darker, and the buttons stay. After the second tap it plays on. |
| 15 | Put a finger on the long bar at the bottom and move it sideways. **Keep it on the screen.** | Small pictures from the film along the top, the time in large numbers, and the words **Let go to play. Slide up to cancel.** |
| 16 | Slide the finger up, away from the bar, and let go. | The film plays on from where it was before you touched the bar. |
| 17 | Move along the bar again. This time let go on it. | The film plays from the new place. **Undo to …** stands at the top for 5 seconds. |
| 18 | Do the same again, and tap **+1 s** within 5 seconds. | The film stands still and moves on one second. It says **Press play when it’s right.** |
| 19 | Tap **Undo to …**. | The film goes back to where it was before you moved the bar, and plays. |
| 20 ★ | While a film plays, slide a finger up in the middle of the picture, then down. End at a normal level. | A tall bar appears and the sound follows your finger. If the bar moves but the sound does not, tell us. If no bar appears, your unit keeps the volume to itself. Tell us, and skip steps 31 and 32. |
| 21 | Tap the arrow that points back. | You are back in the Library. Film A shows a red line and how much is left. |
| 22 ★ | Leave the film if it is still open. Go to **Home**, and tap **Resume**. | The film you just watched is the large one. It carries on where you left it. |

### Chapters and picture

| Step | Do this | This should happen |
|---|---|---|
| 23 | Go to the **Library**. Play film B. If you have none, play film A, and skip steps 24, 25 and 28. | It plays. The bar at the bottom is cut into pieces, one for each chapter. |
| 24 | Tap **Chapters**. If there is no such button, the app found no chapters. Tell us if you know they are there. | The film gets smaller. Beside it is a list of chapters. |
| 25 | Tap a chapter further down. | The film jumps there, and that chapter is marked. |
| 26 | Tap **Picture**. Slide **Brightness** down, and then back up. | The whole screen gets darker and then lighter. If nothing changes, tell us. |
| 27 | Tap **Fill screen**, and then **Whole film**. If you do not see them, this film has the same shape as your screen. Skip this step. | The small film changes its shape, and a bit is cut off at its edges. Then you see the whole film again. |

### Sound

| Step | Do this | This should happen |
|---|---|---|
| 28 | Tap **Sound**, then **Audio track**, and choose the other one. If you do not see **Audio track**, your unit can play only one of them. Tell us, and skip this step. | After a moment you hear the other track. |
| 29 | If you see an arrow beside the words **Audio track**, tap it to go back. Turn on **Clearer voices**. If you do not see it, your unit does not support it. Skip this step. | Voices stand out more. Nothing crackles. |
| 30 | Turn **Clearer voices** off, if you have it. Tap the plus beside **Speed**, listen, and then tap the minus. | It says **1.25×**. The film runs faster, but voices do not get higher. Then it is back to **1×**. |
| 31 | Tap the speaker beside the volume. | No sound. The number beside the volume is 0. |
| 32 | Tap the small film. Then tap **Sound is off. Turn it on**. | The list closes at the first tap. The sound comes back at the second. |

### Subtitles

| Step | Do this | This should happen |
|---|---|---|
| 33 | Go back to the Library. Play film C, and wait until someone speaks. | Subtitles appear by themselves. If they do not, tap **Subtitles** and tell us what you see there. |
| 34 | Tap **Subtitles**. Tap the plus beside **Text size**, then the minus. | The subtitles get larger, and then go back to how they were. |
| 35 | Tap **Later**, then **Sooner**. | It says **0.5 s later**, and then **On time**. |
| 36 | Tap **Off**. Then tap the line under it, such as **Track 1** or a language. | The subtitles go away, and then come back. |

### One film after another

| Step | Do this | This should happen |
|---|---|---|
| 37 | Go back to the Library and open the folder `Shorts`. Tap **Play all 4**. | The first film plays. |
| 38 | Tap **Up next**. Tap the arrow down beside the film at the top. | The other three films are listed. The top one changes places with the one below it. |
| 39 | Tap the small film to close the list. Move the handle on the bar all the way to the right, and let go. | The film ends. **Up next** comes up with the name of the next film, and counts down from 10. |
| 40 | Wait. Touch nothing. | At zero the next film starts. |
| 41 | Move the handle to the end again. Tap **Stop here** before the counting is over. | You are back in the folder. The films that ended say **watched**. |
| 42 | Tap **Up next** in the menu. Tap the round minus beside a film, and then **Undo**. It stays for 6 seconds. | The film is taken off the list, and then comes back in the same place. |
| 43 | Tap **Play all**. Then tap the small picture to the right of the **30** arrow. | The film at the top plays. Then the last one starts. |
| 44 | Move the handle to the end again. | The sign **That was the last one**. |

### An old film, and a broken one

| Step | Do this | This should happen |
|---|---|---|
| 45 ★ | Tap **Find another** if you see it. If not, go to the **Library**. Play film F, the `.wmv`, and watch for a full minute. If you have none, skip steps 45 to 47. | The film plays smoothly, without stops or jumps. It may take a moment to start. If a sign says it **won’t play**, tell us what the sign says. |
| 46 ★ | Listen while film F plays. | You hear the sound, without crackling. Lips and voices match. |
| 47 ★ | Move along the bar at the bottom, and let go further on. | The large time follows your finger. There are no small pictures in this film. That is normal. The film plays on from the new place, with picture and sound. If there is no bar, or the film stays black, tell us. |
| 48 | Go back to the **Library**. Play film H, the broken one. If you have none, skip this step. | No crash. A sign says it **won’t play**, and why. Or it plays as far as the copy goes. |

### Search

| Step | Do this | This should happen |
|---|---|---|
| 49 | Tap **Library** or **Find another**, then **Search**. Tap the box at the top, and type the first letters of a film's name. | A keyboard comes up, and the film appears while you type. If the keyboard hides what is found, tell us. |
| 50 | Tap the cross beside the box. Type a few words that someone says in film C. | The line appears. The app reads subtitles in the background while no film plays. Large films can take many minutes. If nothing comes, go on, and try this step again at the end. |
| 51 | Tap the line. If you have none, skip this step. | Film C starts at that moment. |
| 52 | Go back to **Search**, and tap **Say it**. If you do not see it, your unit does not support it. Skip this step. | Android may first ask if the microphone may be used. Then it says **Listening**. Say the name of a film. It looks for what you said. If it says **That did not work**, tell us if the unit was on the internet. |

### Settings

| Step | Do this | This should happen |
|---|---|---|
| 53 ★ | Go to **Settings**, and tap **Driver on the right**. | Everything changes sides. The menu is now on the right. |
| 54 ★ | Go to the **Library**, and play film A. | The play button is at the right, near the driver. The film itself is not mirrored, and its bar still runs from left to right. |
| 55 ★ | Go back to **Settings**. Choose the side you drive on. Then tap **Day**. | Light colours. You can read everything, also with sun on the screen. |
| 56 ★ | Tap **Night**. | Dark colours that do not glare in the dark. |
| 57 ★ | Tap **Auto**. Turn the car's lights on, and then off. | Showtime changes when the unit itself changes between day and night. If the unit does not change its own colours, Showtime does not either. Tell us which it was. |
| 58 | Tap **Picture**, **Sound** and **Subtitles**, one after another. | Each page opens. No words are cut off, and nothing lies over something else. |
| 59 | Tap **Storage**. | Your drive with the number of videos and how full it is. At the bottom: Showtime and **0.1.1-test**. |
| 60 ★ | In **Settings**, **Storage**, tap **Eject** beside your drive. If you do not see it, your unit does not support it. Skip this step. | The unit's own storage page opens. Eject the drive there, wait until the unit says you may take it out, and go back to Showtime. It says **No longer in use.** If that page has no way to eject, just go back and tell us. |

### Pulling the drive out

The drive has only copies on it, so you can do this safely. If the picture flashes black for a moment while a film plays, here or anywhere else, tell us.

| Step | Do this | This should happen |
|---|---|---|
| 61 ★ | If you ejected the drive, take it out and plug it in again. Go to **Home**, and wait until the large film has colour. Tap **Resume**. While it plays, pull the drive out. | The sign **The USB drive came out**. It names the film and the time where it will carry on. The app does not close. |
| 62 ★ | Plug the drive in again. Touch nothing for a minute. | The film carries on by itself, from the same place. If the unit opens a window of its own for the drive, go back to Showtime. Then the film may wait, paused. Tell us. |
| 63 ★ | Go to the **Library** and play film F, the `.wmv`. While it plays, pull the drive out. Look at the sign, and plug the drive in again. Touch nothing for a minute. If you have no film F, skip this step. | The sign **The USB drive came out** comes up again, with the name of the film and the time. The app does not close. With the drive back in, the film carries on by itself from that time. |
| 64 | Go to the **Library**, and tap **USB drive** at the top if it is not lit. Pull the drive out, and look. Then plug it in again. | The pictures turn grey, and it says **Plug in the USB drive**. With the drive back in, they get their colours back. |

### Leaving the app and turning the car off

| Step | Do this | This should happen |
|---|---|---|
| 65 | Play film E, or any other. Go to the unit's own home screen, and then open Showtime again. | Even a long film starts without a long wait. The sound stops when you leave. Back in Showtime the film is there, paused, at the same place. |
| 66 ★ | Play a film, and note the time it shows. Turn the ignition off, and wait until the screen has been dark for a minute. Turn it on again. | Showtime may come back by itself, with the film paused at that place. If not, open it. The film is there, paused, or you are at **Home** and tap **Resume**. It may be up to 5 seconds earlier. You may first see for a moment that the USB drive came out. Tell us which of these you saw. |
| 67 ★ | Go to **Settings**. Under **When the car starts**, tap **Start playing**. Then do step 66 again. | If Showtime comes back with the film open, the film now plays at once. If Showtime starts at **Home**, it does not. That is how this version works. Afterwards, choose **Stay paused** again. |

### Deleting, last of all

> **Careful: the last step erases a file for good.** Only do it with `delete-me.mp4`. Check the name on the sign before you tap.

| Step | Do this | This should happen |
|---|---|---|
| 68 | In the Library, tap the name **Delete-me**, not its picture. Tap **Delete**, then **Keep it**. | A sign asks **Delete this video?** and names this film. After **Keep it** the film is still there. |
| 69 | Tap **Delete** again, then **Delete video**. Android may ask once more. Say yes. | You are back in the Library, and the film is gone. The file is gone from the drive too. You can check that on a computer. If it says **It could not be deleted**, tell us. |

That was all. Thank you.

## 5. What does not work yet, or depends on your unit

- **Never run on a real unit before.** Anything can look or work differently from what we expect. That is why you are testing.
- **Old and rare films are new in this version.** `.wmv`, `.asf`, `.rm`, `.ogv`, `.m2v` and `.m2ts` films played on a pretend Android 10 unit on a computer, and so did films with DTS or AC-3 sound, MPEG-2, DivX 3 and 10-bit films. That is all we know so far. **Not proven yet:**
  - Any of this on a real unit, or on the kind of processor most units have (ARM).
  - VLC together with your unit's own video hardware.
  - Whether you really hear the sound. The pretend unit has none.
  - VLC on Android 11 and newer.
  - `.rmvb` and `.ogm` films, very old `.mpg` films from a Video CD, and some very old `.flv` and `.avi` films.
  - Large films on slow units. They may stutter.
- **Known limits of these films:**
  - Subtitles inside `.wmv`, `.rm` and `.ogm` films, and inside `.m2ts` films from a camcorder, are not shown.
  - There are no small pictures while you move along the bar, if Android itself cannot read the film.
  - In a few films you cannot jump to another place. Such a film starts from the beginning when you open it again, when the drive comes back, and after you left the app, also where a sign names a time. If such a film opens paused, it stays black until you press Play.
  - If such a film has a bad spot, it starts again from the beginning once. The second time, Showtime says it won't play. It also says so when another fault comes less than half a minute after the first.
  - Showtime shows how long these films are only after you have played them once. If VLC was a little wrong about it, the library keeps that time.
- **Pulling out another drive** can, on a few units with Android 10, stop the film that plays and say it is damaged. This can happen where the unit gives a drive a name such as `usbotg`. The film is fine: open it again after about 10 seconds.
- **These depend on your unit:** very large films (4K), 10-bit and HDR films, and Dolby (AC-3) or DTS sound. If the unit cannot play them by itself, VLC tries. Films larger than 4K may be refused. Playing a film in VLC is more work for the unit. If a film stutters, or has no sound, tell us.
- **Play, pause and next on the steering wheel or the unit's own keys** do nothing in Showtime.
- **A film stops when you leave the app.** There is no sound in the background.
- **Some films may not be listed.** On Android 10 Showtime finds every kind by itself. On Android 11 and newer, rarer kinds such as `.rm`, `.vob`, `.divx` and `.tp` can stay out of sight when Showtime already finds other films on the drive. Go to **Settings**, **Storage**, tap **Look for more films** under that drive, then **Use this folder**.
- **Subtitles in `.ass` files** beside a film are often not found. `.srt` files usually are. Subtitles inside the film work too.
- **Choosing which seats hear the sound** is not in this version. You will not see it.
- **Say it**, **Eject**, **Clearer voices** and **Soften loud scenes** only show on units that support them. **Say it** may need the internet, through the unit's own voice service.
- **Starting the car does not open Showtime.** The unit decides which app comes back.
- **Brightness:** once you have moved the slider, Showtime keeps that brightness and no longer follows the unit. Removing the app and installing it again undoes this.
- **The app is in English only.**

## 6. What to send us

Tell us about every step where something else happened. It also helps to hear that everything went well. You need no technical logs. A photo of the screen says a lot.

Send it to whoever gave you the app. If you can open the project on GitHub, you can also put it in a [new issue](https://github.com/DevWael/showtime/issues).

> **Other people can read issues on GitHub.** Leave out your name, address and number plate. Check your photos for private film names and for faces.

Copy this and fill it in:

```
Head unit (make and model):
Android version:
Car, and which side you drive on:
USB drive (size, and format if you know it):

Steps I did: all / only the stars

Step number:
What happened:
Does it happen every time:
Photo: yes / no

Step number:
What happened:
Does it happen every time:
Photo: yes / no

Anything else, good or bad:
```

You find the make, model and Android version in the unit's own settings, under "About", "About device" or "System". The make is often on the front of the unit too.

## 7. For developers: what still needs an emulator or a real unit

`tools/check.sh` covers logic, layout and screenshots in Robolectric. Robolectric stands in for Android itself, so it says nothing about real dialogs, drives, decoders and timing. An Android 10 and an Android 15 emulator were used as well, but not for everything below. VLC was only tried on the Android 10 one, which has no sound and no ARM processor. Real units are still untested.

**Emulator, on API 29, 33 and the newest, at 1280 × 720 and at 1024 × 600**

- Install, start screen, hidden system bars, launcher icon.
- The question about videos: no, yes, and no twice. After the second no, the first tap on **Allow videos** has to open the unit's settings, also after the app was closed and opened again, and the app goes on once it is allowed there. From API 34 also "selected videos only": only those show, and the Library has **Choose more videos**.
- The question before a film is deleted: yes and no, for a film on the tablet, on USB and on an SD card.
- Picking a folder, and that it still works after a restart. From Android 11 the root of many SD cards cannot be picked, but a folder on it can.
- "Animator duration scale" off, in the developer options. Nothing slides, grows or shrinks, pages only fade, and everything still works.
- Anything at all on Android 17. The tests stop at 16.
- A dial or keyboard, and the screen reader.
- Whether the keyboard covers the lower search results.

**Delete on the Android 10 emulator**

1. Allow videos. Delete an mp4 on the tablet and one on an SD card. Android usually does not ask again, because videos are allowed already. Check with `adb shell ls` that the file is gone.
2. Tap **Keep it**, and if Android does ask, say no. The film must stay.
3. The same with an `.avi` and a `.vob`, on the tablet, an SD card and a USB drive. After that `adb shell content query --uri content://media/external/file --projection _data` has no row of theirs left.
4. Compare the drive's size in Settings, Storage with `df`.

**Finding films on the Android 10 emulator**

1. Put `.avi`, `.wmv`, `.rm`, `.vob`, `.divx`, `.mkv` and `.mp4` files on the tablet, an SD card and a USB drive. All are found, and nobody asks for a folder. Storage has no **Look for more films**.
2. Copy another `.avi` while Showtime is open. It shows up after you leave the app and come back.
3. Pull a large drive out while it is being searched. The app stays open.

**Real unit**

- Drives: in and out at Home, in the Library, during the search for videos and while a film plays. Drives that hang, and that Android does not close the app. Telling USB from SD. Drive sizes on Android 10.
- Units that do not list USB drives: the question for a folder comes once for each drive, and not again after a restart. On Android 10 it only comes where the app cannot look into the drive itself. How long the search of a large, slow drive takes there.
- From Android 11: Look for more films, in Settings, Storage: choosing a folder brings the kinds that Android hides, and the row goes.
- Which file endings Android lists on each version, and hides on others.
- With VLC: ARM processors, the unit's own video decoder, sound that can be heard, Android 11 and newer, `.rmvb` and `.ogm`. Pulling the drive out while a `.wmv` plays, DTS and AC-3 sound, 10-bit films, and how large a film a slow unit still shows without stutter. A film taken over by VLC starts where it should, and keeps its picture after a pause.
- Real decoders, the errors they give, and the limits they report. Smooth playback, and pictures while dragging on a slow drive. Broken and half-copied films.
- Sound focus: navigation prompts should turn the film down, and a phone call should stop it. Whether it plays on after the call. How Clearer voices and Soften loud scenes sound.
- Volume and brightness of the unit, its own volume buttons, and whether its day and night mode reaches apps. A unit that keeps its own bars on screen.
- Ignition off and on: whether the process survives, or is restored, or the app starts fresh.
- The reverse camera while a film plays. It can take the screen or the decoder. Whether the film comes back, and the bars stay hidden.
- Eject from the Storage page: the unit's own storage page behind it, and that nothing of ours keeps the drive busy.
- The voice service: in a noisy car, without internet, after a no to the microphone, and how loudness moves the bars.
- Subtitle files beside a film: in Android's own list, in a picked folder, and on USB drives on Android 10. How fast subtitles are read from large films on slow drives.
- How smoothly the app moves: turning pages, opening and closing a panel, buttons coming and going. Film it in slow motion if it stutters. Library, Player and Up next working together for hours.
