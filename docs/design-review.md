# LocalMusic design review

## Now Playing actions

Three directions considered for the three-dot menu on the full player:

1. **Song sheet (selected):** dim the player, show cover/title/artist, put Favorite, Playlist and Download in a short row, then group the remaining actions. The song stays recognizable under the sheet. This is implemented as `SongActionSheet`.
2. **Small popover:** fast for two or three commands, but cramped for lyrics, download, artist, preference and playback actions.
3. **Full detail page:** room for artwork and explanations, but too much navigation for a frequent action.

The sheet keeps its actions near the song, uses at least 48 dp row height, and leaves the artwork in view. “Start a Jam” sits at the top of Explore. The existing general menu also retains it. Avoid this song remains distinct from Wrong audio/video.

## Your year in music

The Settings entry opens a six-card story for any year with listening data: opening count, top song, top artists, repeat listening, genres, and a final share card. Each card is rendered from this phone's recorded listening history. A card can be shared as a 1080 × 1920 PNG. Sparse years show the data available rather than invented totals. The cards use the top song's cover where available, with color and type carrying the rest of the layout.

## Source notes

I used these as design and writing checks; links point to the source rather than republishing articles.

1. [Wikipedia's signs of AI writing](https://en.wikipedia.org/wiki/Wikipedia:Signs_of_AI_writing): remove generic promises, formulaic headings and claims without substance.
2. [Apple Writing](https://developer.apple.com/design/human-interface-guidelines/writing): use direct, contextual control labels.
3. [Apple Menus](https://developer.apple.com/design/human-interface-guidelines/menus): group commands by purpose and make the important ones easy to find.
4. [Apple Sheets](https://developer.apple.com/design/human-interface-guidelines/sheets): keep the originating view visible while showing related actions.
5. [Apple Layout](https://developer.apple.com/design/human-interface-guidelines/layout): keep hierarchy clear across screen sizes.
6. [Apple Typography](https://developer.apple.com/design/human-interface-guidelines/typography): use size and weight to create hierarchy, not decoration.
7. [Apple Images](https://developer.apple.com/design/human-interface-guidelines/images): use crisp, meaningful artwork without stretching it.
8. [Android accessibility guidance](https://developer.android.com/codelabs/jetpack-compose-accessibility): keep touch targets large enough to use.
9. [Nielsen Norman Group on visual design principles](https://www.nngroup.com/articles/principles-visual-design/): align and group content to show relationships.
10. [Nielsen Norman Group on minimalism](https://www.nngroup.com/articles/characteristics-minimalism/): remove visual noise that does not help a task.

These are principles, not a claim that a particular app's visual style can be copied. Album covers are fetched as the music's existing metadata provides them; no stock photography was added to pretend it was part of a listener's history.

## Jam website follow-up

- Laptop view: text scales strangely. Reproduce at different window widths, browser zoom levels, and display scaling settings before changing typography. Reported by the user; intentionally left unfixed for now.
