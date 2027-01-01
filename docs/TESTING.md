# Testing Showtime

Thank you for helping. Showtime is a video player for head units, the Android screens built into cars. This is its first test version. So far only a computer has tested it, never a real head unit. What you see on your unit is what we need to know.

You need no technical knowledge. Follow the steps, and tell us where something else happens than what is written here.

- **Time:** about an hour and a half for everything.
- **Only have 15 minutes?** Do only the steps with a ★. They matter most on a real unit: smooth picture, sound, pulling the drive out and back in, carrying on after the ignition was off, button size, day and night, and right-hand drive.

## 1. Get the app onto your unit

Your unit needs **Android 10 or newer**. Look in the unit's own settings, under "About", "About device" or "System".

1. **Remove an older Showtime first**, if there is one. Test versions built on different computers do not install over each other. Removing it also removes the places you had reached in your films, your Up next list and your settings. Your films stay.
2. Get the file **Showtime-0.1.0-test.apk** from the [releases page](https://github.com/DevWael/showtime/releases), or from whoever sent you this guide. If the unit has a browser, you can download it there. If not, use a computer and copy the file to a USB drive.
3. Open the file on the unit. Use its file manager, often called "Files", "File manager" or "My files".
4. Android asks if you allow installing apps from this source. Allow it. The name of this setting differs per unit.
5. Android or Play Protect may warn that it does not know this app. That is normal for a test version which is not from a shop. Only go on if you got the file from one of those two places.
6. Tap **Install**.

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
| **F** | An old film ending in `.wmv` | It will not play, and the app should say so nicely |
| **G** | A copy of any short film, called `delete-me.mp4` | You delete this one at the end |

Put A, B, C, E, F and G straight on the drive, not in a folder. It is fine if you miss one. Skip its steps.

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

If something goes wrong, note the number and go on. If you get lost, go to **Home**. To leave a film, tap the arrow at the top that points back. If you do not see it, tap the film once. Small screens show some buttons as a picture without the word.

### Starting for the first time

| Step | Do this | This should happen |
|---|---|---|
| 1 ★ | Open **Showtime**. | The sign **Bring your own films** comes up, with the button **Use videos on the USB drive**. If it names an SD card while you plugged in a USB drive, or only this tablet, tell us. |
| 2 ★ | Tap that button, then **Allow videos**. Say yes to Android's question. If it offers a choice, allow all videos. | **Finding your videos**, with a number that goes up. Then Home opens by itself. This can take two minutes. If the app asks you to **Show us your videos**, tap **Choose folder**, then **Use this folder**, and tell us it asked. |

### Home

| Step | Do this | This should happen |
|---|---|---|
| 3 | Look at Home. Tap nothing. | One large film with a **Play** button, and a row of smaller ones below. Each gets a picture. That can take a moment. |
| 4 ★ | Tap every word in the menu at the side, one after another: **Library**, **Up next**, **Search**, **Settings**, **Home**. | Each opens at the first tap. The buttons are large enough to hit without aiming. |

### Library

| Step | Do this | This should happen |
|---|---|---|
| 5 | Tap **Library**, then **USB drive** at the top if it is not lit. | Your films with pictures and lengths. The folder `Shorts` comes first. |
| 6 | Tap the large arrow down beside the films. No arrows? Then they all fit on your screen. Skip this step. | The next films slide in. The numbers between the arrows change. |
| 7 | Tap **Newest** at the top, and choose **Name, A to Z**. | The films stand in order of the alphabet. Folders stay in front. |
| 8 | Tap the folder `Shorts`. | A list of the films in it. One is shown large. |

### The page of a film

| Step | Do this | This should happen |
|---|---|---|
| 9 | Tap **Details**. | A page with the film's length, where it is stored and the name of its file. |
| 10 | Tap **Add to Up next**. | **Added. Plays next** under the title. **Up next** in the menu shows a 1. |

### Playing a film

| Step | Do this | This should happen |
|---|---|---|
| 11 ★ | Tap **Library** and find film A. Tap its picture. Watch for a full minute. | The film fills the screen and plays smoothly. Lips and voices match. |
| 12 | Touch nothing for 5 seconds. Then tap the film once. | The buttons slide away by themselves. Your tap brings them back. |
| 13 ★ | While a film plays, tap the round **30** arrow twice, quickly. | The film jumps ahead one minute. You see **+30**, then **+60**. Both taps were easy to hit. |
| 14 | Tap the red button to pause. Then tap it again. | The film stops and gets darker, and the buttons stay. After the second tap it plays on. |
| 15 | Put a finger on the long bar at the bottom and move it sideways. **Keep it on the screen.** | Small pictures from the film along the top, the time in large numbers, and the words **Let go to play. Slide up to cancel.** |
| 16 | Slide the finger up, away from the bar, and let go. | The film plays on from where it was before you touched the bar. |
| 17 | Move along the bar again. This time let go on it. | The film plays from the new place. **Undo to …** stands at the top for 5 seconds. |
| 18 | Do the same again, and tap **+1 s** within 5 seconds. | The film stands still and moves on one second. It says **Press play when it’s right.** |
| 19 | Tap **Undo to …**. | The film goes back to where it was before you moved the bar, and plays. |
| 20 ★ | While a film plays, slide a finger up in the middle of the picture, then down. | A tall bar appears and the sound follows your finger. If no bar appears, your unit keeps the volume to itself. Tell us, and skip steps 31 and 32. |
| 21 | Put the sound back to normal. Then tap the arrow that points back. | You are back in the Library. Film A shows a red line and how much is left. |
| 22 ★ | Go to **Home**, and tap **Resume**. | The film you just watched is the large one. It carries on where you left it. |

### Chapters and picture

| Step | Do this | This should happen |
|---|---|---|
| 23 | Go to the **Library**. Play film B. | It plays. The bar at the bottom is cut into pieces, one for each chapter. |
| 24 | Tap **Chapters**. If there is no such button, the app found no chapters. Tell us if you know they are there. | The film gets smaller. Beside it is a list of chapters. |
| 25 | Tap a chapter further down. | The film jumps there, and that chapter is marked. |
| 26 | Tap **Picture**. Slide **Brightness** down, and then back up. | The whole screen gets darker and then lighter. |
| 27 | Tap **Fill screen**, and then **Whole film**. If you do not see them, this film has the same shape as your screen. Skip this step. | First the black bands go, and a bit of the film is cut off at the edges. Then the whole film shows again. |

### Sound

| Step | Do this | This should happen |
|---|---|---|
| 28 | Tap **Sound**, then **Audio track**, and choose the other one. If you do not see **Audio track**, your unit can play only one of them. Tell us, and skip this step. | After a moment you hear the other track. |
| 29 | Go back to the **Sound** list. Turn on **Clearer voices**. If you do not see it, your unit does not support it. Skip this step. | Voices stand out more. Nothing crackles. |
| 30 | Turn **Clearer voices** off, if you have it. Tap the plus beside **Speed**. | It says **1.25×**. The film runs faster, but voices do not get higher. |
| 31 | Tap the minus to go back to **1×**. Then tap the speaker beside the volume. | No sound. The number beside the volume is 0. |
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
| 42 | Tap **Up next** in the menu. Tap the round minus beside a film, and then **Undo** within 5 seconds. | The film is taken off the list, and then comes back in the same place. |
| 43 | Tap **Play all**. Then tap the small picture to the right of the **30** arrow. | The film at the top plays. Then the last one starts. |
| 44 | Move the handle to the end again. | The sign **That was the last one**. |

### A film that cannot play

| Step | Do this | This should happen |
|---|---|---|
| 45 | Tap **Find another**. Play film F, the `.wmv`. | No crash and no black screen. A sign says it **won’t play here**, and that your file is fine. |

### Search

| Step | Do this | This should happen |
|---|---|---|
| 46 | Tap **Library**, then **Search**. Tap the box at the top, and type the first letters of a film's name. | A keyboard comes up, and the film appears while you type. If the keyboard hides what is found, tell us. |
| 47 | Tap the cross beside the box. Type a few words that someone says in film C. | The line appears. The app reads subtitles in the background while no film plays. Large films can take many minutes. If nothing comes, go on, and try this step again at the end. |
| 48 | Tap the line. If you have none, skip this step. | Film C starts at that moment. |
| 49 | Go back to **Search**, and tap **Say it**. If you do not see it, your unit does not support it. Skip this step. | Android may first ask if the microphone may be used. Then it says **Listening**. Say the name of a film. It looks for what you said. |

### Settings

| Step | Do this | This should happen |
|---|---|---|
| 50 ★ | Go to **Settings**, and tap **Driver on the right**. | Everything changes sides. The menu is now on the right. |
| 51 ★ | Go to **Home**, and tap **Resume**. | The play button is at the right, near the driver. The film itself is not mirrored, and its bar still runs from left to right. |
| 52 ★ | Go back to **Settings**. Choose the side you drive on. Then tap **Day**. | Light colours. You can read everything, also with sun on the screen. |
| 53 ★ | Tap **Night**. | Dark colours that do not glare in the dark. |
| 54 ★ | Tap **Auto**. Turn the car's lights on, and then off. | Showtime changes when the unit itself changes between day and night. If the unit does not change its own colours, Showtime does not either. Tell us which it was. |
| 55 | Tap **Picture**, **Sound** and **Subtitles**, one after another. | Each page opens. No words are cut off, and nothing lies over something else. |
| 56 | Tap **Storage**. | Your drive with the number of videos and how full it is. At the bottom: Showtime and **0.1.0-test**. |
| 57 ★ | In **Settings**, **Storage**, tap **Eject** beside your drive. If you do not see it, your unit does not support it. Skip this step. | The unit's own storage page opens. Eject the drive there, wait until the unit says you may take it out, and go back to Showtime. It says **No longer in use.** If that page has no way to eject, just go back and tell us. |

### Pulling the drive out

The drive has only copies on it, so you can do this safely.

| Step | Do this | This should happen |
|---|---|---|
| 58 ★ | Plug the drive in, if it is out. Go to **Home**, and wait until the large film has colour. Tap **Resume**. While it plays, pull the drive out. | The sign **The USB drive came out**. It names the film and the time where it will carry on. The app does not close. |
| 59 ★ | Plug the drive in again. Touch nothing for a minute. | The film carries on by itself, from the same place. |
| 60 | Go to the **Library**. Pull the drive out, and look. Then plug it in again. | The pictures turn grey, and it says **Plug in the USB drive**. With the drive back in, they get their colours back. |

### Leaving the app and turning the car off

| Step | Do this | This should happen |
|---|---|---|
| 61 | Play any film. Go to the unit's own home screen, and then open Showtime again. | The sound stops when you leave. Back in Showtime the film is there, paused, at the same place. |
| 62 ★ | Play a film, and note the time it shows. Turn the ignition off, and wait until the screen has been dark for a minute. Turn it on again. | Showtime may come back by itself, with the film paused at that place. If it does not, open it and tap **Resume**. It may be up to 5 seconds earlier. Tell us which of the two it was. |
| 63 ★ | Go to **Settings**. Under **When the car starts**, tap **Start playing**. Then do step 62 again. | If Showtime comes back by itself, the film now plays at once. If you have to open Showtime yourself, it does not. That is how this version works. Afterwards, choose **Stay paused** again. |

### Deleting, last of all

> **Careful: the last step erases a file for good.** Only do it with `delete-me.mp4`. Check the name on the sign before you tap.

| Step | Do this | This should happen |
|---|---|---|
| 64 | In the Library, tap the name **Delete-me**, not its picture. Tap **Delete**, then **Keep it**. | A sign asks **Delete this video?** and names this film. After **Keep it** the film is still there. |
| 65 | Tap **Delete** again, then **Delete video**. Android may ask once more. Say yes. | You are back in the Library, and the film is gone. The file is gone from the drive too. You can check that on a computer. If it says **It could not be deleted**, tell us. |

That was all. Thank you.

## 5. What does not work yet, or depends on your unit

- **Never run on a real unit before.** Anything can look or work differently from what we expect. That is why you are testing.
- **These films do not play:** `.wmv`, `.asf`, `.rm`, `.rmvb`, `.ogv`, `.ogm` and `.m2v`. Nor do many `.mts` and `.m2ts` files straight from a camcorder or Blu-ray disc, very old `.mpg` files from a Video CD, and some very old `.flv` and `.avi` files. The app should say so.
- **These depend on your unit:** very large films (4K and up), 10-bit and HDR films, and Dolby (AC-3) or DTS sound. If the unit cannot play the only sound in a film, the app says the whole film will not play. Some old films may play without sound.
- **Play, pause and next on the steering wheel or the unit's own keys** do nothing in Showtime.
- **A film stops when you leave the app.** There is no sound in the background.
- **Some films may not be listed.** If Showtime already finds films on a drive, rarer kinds such as `.vob`, `.divx` and `.tp` can stay out of sight.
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

`tools/check.sh` covers logic, layout and screenshots in Robolectric. The cloud machines cannot run an emulator, so none of this has been tried.

**Emulator, on API 29, 33 and the newest**

- Install, start screen, hidden system bars, launcher icon.
- The real dialogs for permission, delete and picking a folder. A second "no", and "selected videos only" from API 34. From Android 11 the root of many SD cards cannot be picked, but a folder on it can.
- Anything at all on Android 17. The tests stop at 16.
- A dial or keyboard, and the screen reader.
- Whether the keyboard covers the lower search results.

**Delete on the Android 10 emulator**

1. Allow videos. Delete an mp4 on the tablet and one on an SD card. Android should ask. Say yes, then check with `adb shell ls` that the file is gone.
2. The same, but say no. The film must stay.
3. The same with an `.rm` file.
4. Compare the drive's size in Settings, Storage with `df`.

**Real unit**

- Drives: plugging in and pulling out, drives that hang, and that Android does not close the app. Telling USB from SD. Drive sizes on Android 10. Units that do not list USB drives.
- Which file endings Android lists on each version, and hides on others.
- Real decoders, the errors they give, and the limits they report. Smooth playback, and pictures while dragging on a slow drive.
- Sound focus with navigation prompts. How Clearer voices and Soften loud scenes sound.
- Volume and brightness of the unit, and whether its day and night mode reaches apps.
- Ignition off and on: whether the process survives, or is restored, or the app starts fresh. A reversing camera that takes the screen or the decoder.
- Eject from the Storage page, and the unit's own storage page behind it.
- The voice service, and how loudness moves the bars.
- Subtitle files beside a film: in Android's own list, in a picked folder, and on USB drives on Android 10. How fast subtitles are read from large films on slow drives.
- How smoothly the app moves, and Library, Player and Up next working together for hours.
