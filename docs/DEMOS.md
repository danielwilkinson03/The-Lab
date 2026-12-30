# Exercise demos

A 3D body that does an exercise over and over, with the working muscles colored, and with two or three common mistakes to look at. It is on an exercise's page. "Show me how" in a workout and the eye button in every list where an exercise is picked open that page. The switch is "Exercise demos" in Settings.

## Where they come from
[TalktoFit 3D Exercises](https://github.com/cihataykas/talktofit-3d-exercises), MIT License. Its name and logo are not under that license, so the app only names it on the Licenses page. The commit we took is in `demos/version.txt`.
- The body was made by its author with an AI 3D generator (Tripo AI, on a paid plan). The author states that they own it and share it under the same license.
- Some gym machines are from gym3d by devteamdrew, also MIT.
- Both notices are in `core/src/main/assets/licenses/ExerciseDemos-MIT.txt`, which the Licenses page in Settings shows.

Looked at and not used: open-exercises-3d (share-alike license, less detail, fewer matches), free-exercise-animations (only 88) and free-exercise-db (unclear who owns the pictures).

## Which exercise shows what
`exercise-demos/demos.txt` has one line for each exercise with a demo: 418 of the 530. The last column says how the demo differs from the exercise, and the app shows it under the picture. An exercise without a fitting demo has no line and the app shows nothing. **Leave one out rather than show another exercise without saying so.** The owner's own exercises have none.

To add or change one, or to take a newer version:
1. Download the source into a new folder outside this repo. Read its license again.
2. Change `demos.txt`.
3. Run `python3 -I exercise-demos/make_demos.py <that folder> <its commit>` (needs numpy).
4. Run `./gradlew :exercise-player:testDebugUnitTest :feature:workouts:testDebugUnitTest`, and look at the simulated phone's `phone-exercise*.png` pictures.

## How they are stored
The source stores every joint of every frame as twelve decimals, about 96 MB for our demos. `make_demos.py` stores a joint as a turn and a place in whole numbers, and only the steps between frames, which brings it to about 19 MB in the app. `Packed.kt` turns that back. Compared with the source, no joint or point is off by more than 0.1 mm. `make_demos.py` and `Packed.kt` must change together.

## How they are drawn
`exercise-player/` draws with OpenGL ES 3, which is part of Android, so there is no extra package. The drawing code is the source's own Android player, cut down to what we use. One thing differs: the source lets the graphics card move the skin, by drawing into textures of floats. The simulated phone tore the body apart that way, so here the processor moves it (`Skin.bend`, about 40,000 points up to 30 times a second). That also means that `DemosTest` checks exactly what is drawn. `Demos`, `Packed`, `ExercisePlayer`, `ExercisePlayerView` and `PlayerLook` are ours.
- Nothing is downloaded and nothing is saved.
- A drag to the side turns the body and two fingers zoom. A drag up or down scrolls the page.
- It only draws while it moves and is in view, at most 60 times a second.
- With Android's "Remove animations" on, it starts paused.
- The body is gray, muscles have the color of the tab, helpers are paler, and red marks a mistake. The app gives it the colors, see `DemoCard`.

Tests can't draw it, so their pictures of an exercise's page have an empty space there. `scripts/phone_check.py` draws one on the simulated phone.
