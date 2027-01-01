# Trying out Showtime

What to do, and what should happen. No knowledge of the code is needed. Write down what differs, with the name of the car unit and its Android version, and take a photo.

## Install it

1. Is there an older Showtime on the unit? **Remove it first**: hold its icon, then Uninstall. Each computer signs the app with a key of its own, so Android refuses a file from another computer with "App not installed". Removing the app also clears its settings, its list and the places it remembers. Your films stay.
2. Copy `app-debug.apk` to a USB drive and plug it in.
3. Open it with the unit's file app. Android asks once whether that app may install others. Allow it.
4. Open Showtime. It needs Android 10 or newer and a landscape screen.

With a computer and a cable: `adb uninstall app.showtime`, then `adb install app-debug.apk`.

## Put on a USB drive

Use a drive formatted as FAT32 or exFAT. Put on it:

- at least eight films, so the library has a second page. Mix kinds: `.mp4`, `.mkv`, `.webm`
- a folder with three or more clips
- a film with chapters, two sound tracks and subtitles inside
- a film with a subtitle file beside it with the same name: `Holiday.mp4` and `Holiday.srt`
- a film with a very long name
- a broken film: copy a large one and pull the drive out half-way
- a film you do not need, to delete
- a text file named `notes.txt`, which must not show up

If you have them: a second drive without films, an SD card with one film, and a very large 4K film.

## The first start

| Do | Expect |
|---|---|
| Open the app | The start picture, then "Bring your own films" |
| Tap "Use videos on …" | "Let Showtime see your videos" |
| Tap "Allow videos", and say no | The same page stays |
| Tap "Allow videos" again, and say yes | "Finding your videos", then Home by itself |
| Say no twice, then tap "Allow videos" | The unit's settings for Showtime open. Allow it there, go back: the app goes on |
| Android 14 or newer: allow only some videos | Only those show up. The library has "Choose more videos" |
| "Show us your videos" comes up | This unit does not list the drive. Tap "Choose folder", then "Use this folder". It asks once for each drive |

## Each screen

| Screen | Do | Expect |
|---|---|---|
| Home | Tap Resume | The picture grows until it fills the screen, and the film carries on where it was |
| | Tap Back in the film | It shrinks back into the same picture. Then the menu, and last the title |
| | Tap Start over | The film starts at the beginning |
| | Tap a small picture, then the name below one | The picture plays the film. The name opens its page |
| Library | Tap the drives at the top | The films of that drive |
| | Tap the arrows | The cards move by one page. The count changes, as in "7 to 12 of 21" |
| | Tap Sort by | A panel. Your choice is still there after a restart |
| | Open a folder, tap Play all | The first film plays, the others wait in Up next |
| A film’s page | Tap Add to Up next | It says which place it has. Undo takes it off again |
| | Tap Delete, then Keep it | Nothing is deleted |
| | Delete video, and say no to Android | Nothing is deleted |
| | Delete video, and say yes | The film is gone here and on the drive |
| Up next | Take a film off | Its row fades, and Undo stands there for 6 seconds. Then the others close up |
| | Tap Undo in time | The row comes back in its old place |
| | Tap the up and down arrows | The rows change places |
| | Tap Play all | The first film that can play starts |
| Search | Type part of a title | The film |
| | Type words someone says in a film with subtitles | The line. A tap plays from there |
| | Type nonsense | "Nothing called …", or the closest film |
| | Tap Say it, allow the microphone, say a title | The bars move while it listens, and then the search. Without a voice service there is no such button |
| Settings, In the car | Driver on the right | Menu and controls change sides. Films and pictures are not turned round |
| | Day, Night, Auto | The colours change. Auto follows the unit |
| Settings, Sound | Move the volume | The unit’s volume moves with it |
| Settings, Subtitles | Change size and background | The example changes at once |
| Settings, Storage | Tap Eject on the drive | "Safe to take out.", or the unit’s own storage page opens |

## The player

| Do | Expect |
|---|---|
| Wait 5 seconds | The controls leave. A tap anywhere brings them back |
| Tap pause | The film stops and gets darker. The controls stay |
| Tap 30 three times | "+90" at the side. The film moves by that much |
| Drag along the bar | Time and picture follow the finger. Let go: it plays from there. Slide up first: it goes back to where it was |
| After a long jump | "Undo to …", and buttons for one second back and on |
| Chapters | The film gets smaller, the list comes in. A tap goes to that chapter |
| Picture | Brightness, Whole film or Fill screen |
| Subtitles | Pick one, change the size. Sooner and Later move the lines by half a second |
| Sound | Volume, the other sound track, Speed. Voices keep their pitch |
| Up next | The list, without leaving the film |
| Tap the small film beside a panel | The panel closes |
| Drag up or down on the film | The volume changes, and its level shows for a moment |
| Let the film end | The next film, with a countdown. Play now and Stop here both work. With nothing waiting: "That was the last one" |
| Play the broken film | "… won’t play", with why, and another film to play. The app does not close |
| Pull the drive out while it plays | "The USB drive came out". Plug it in: the film carries on from there |
| Turn the car off and on | The film is where it was. It plays or waits, as chosen in Settings, In the car |

Tap quickly, twice, on buttons everywhere. A double tap never presses what has just come under the finger.

## With animations off

In Android’s developer options set "Animator duration scale" to off. Then nothing slides, grows or shrinks. Pages fade for a moment, buttons get brighter under the finger, and the bars of Say it stand still. Everything still works.

## Still needs a real unit or an emulator

The tests on the computer play the whole app on Android 10, 13 and 16, but they stand in for Android itself. Try these on **Android 10, 13 and the newest**, at 1280 × 720 and at 1024 × 600:

- [ ] Android’s question about videos: no, yes, no for good, and only some (14 and newer)
- [ ] Android’s question before a film is deleted: yes and no, for a film on the unit, on USB and on an SD card
- [ ] USB in and out: at Home, in the library, during the search, and while a film plays
- [ ] A unit that does not list USB drives: the folder question, also after a restart
- [ ] Eject: nothing keeps the drive busy
- [ ] Smooth moves: Home to film and back, turning pages, opening and closing a panel. Film it in slow motion if it stutters
- [ ] Animator scale 0, as above
- [ ] The microphone: the question, a noisy car, no internet
- [ ] Picture and sound of each kind of film, and what the unit cannot play
- [ ] The unit’s own bars, its volume buttons, the reverse camera and a phone call while a film plays
