# Changes to make to the design while building

The screens scored 96 and 95 out of 100 in the last review. These are the points both reviewers left open. Where this page and a picture in `design/` disagree, this page wins.

## Screens
- **Up next in the player**: give each row up and down, like the full Up next page. Use the round ringed play mark at a smaller size.
- **Up next page**: picture and name first, the three buttons at the far end of the row, mirrored for right-hand drive.
- **Speed**: add a Speed row (minus, `1×`, plus; 0.5× to 2×) to the Sound panel, same control as Text size. Keep the pitch of voices.
- **Library**: the count reads "1 to 6 / of 21" on two lines. Add a state for a missing drive: grey USB tab, "Plug in the USB drive", button to the SD card.
- **Jumped**: at least 32dp between Back and Undo. Centre arrow and label in the one-second buttons by eye.
- **Added**: Undo and See Up next replace the "Add to Up next" button in the row. Nothing covers the picture.
- **Chevrons**: one brightness everywhere, centred on the title and its second line.
- **Nothing heard**: a plain microphone with flat sound bars. The crossed microphone is only for a blocked microphone.
- **Volume**: 0 to 100, like brightness. Fill both with the warm off-white of picked tabs and give them an end handle.
- **Subtitle timing**: buttons say "Sooner" and "Later"; the value reads "On time" or "0.5 s later".
- **Drive not plugged in**: progress bars turn grey with the pictures.
- **Day progress bars**: a brighter coral on the dark track, at least 4.5:1.
- **Empty Up next**: "Tap a film's title, then Add to Up next."

## Movement
- A tap anywhere on the screen brings the controls back, not only on the picture.
- A panel opens: the left buttons start to fade in only after the bottom bar has gone (about 110 ms).
- A panel closes: the panel leaves in 120 ms; the top bar starts at 110 ms; the play buttons start at 80 ms. The panel edge never crosses live labels.
- A control takes taps only while it can be seen. A tap the double-tap guard ignores shows no press.
- A tap on the small film closes the panel. Empty space beside the controls must not swallow it.
- Cancelling a drag restores the chapter list as it was. The list holds still while dragging and slides once on release.
- Hint, badge and start mark leave together after a drag, over 200 ms. A skip badge stays fully visible for 650 ms.
- Going back from a film shrinks it into the card it came from; if that card is off screen, crossfade in 120 ms.
- Removing a row: it fades, then the others close up with Settle in 220 ms. Undo plays it backwards.
- Reduced motion: never brighten the film when it is tapped, and crossfade Home and film in 150 ms instead of going through black.
- Distances: menu 72dp, cards 40, bars 104, left buttons 64, panel its full width. Backdrop fades in 160 ms. Fades take 60% of their move.
