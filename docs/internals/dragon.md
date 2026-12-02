# The dragon

How the game API reads the dragon fight from the world, the server's tables and chat. How features read the API is in [the game API](api.md).

## The world first, then the server's tables, then chat

Each fact is read from the world when the world shows it, checked against the tab list and the boss bar, and named and timed by chat. Chat says nothing when an eye is taken back, while the altar's frames show every eye placed or taken, and the egg's tower drains and rebuilds block by block. Chat alone was rejected for that reason. Sources that disagree are counted, so a server change shows up rather than being settled quietly.

## An eye in a frame means the egg is whole

Eyes go in only once the egg is whole: in every captured cycle the frames were empty while the egg rebuilt. So an eye in a frame reads as summoning, even when the API never saw the egg rebuild, as in a capture started mid-cycle. Trusting only the egg's blocks was rejected, because a capture that missed the rebuild then read every eye placed as an egg still rebuilding.

## An eye's placer comes from the chat line on its tick

The frames show that an eye was placed, and the chat line on the same tick names the player and the eye, writing "You" for the player, whose own name the API puts back. Each of 238 placements in the captures had its line on that tick. Two eyes on one tick, 9 of 229 in the captures, get no placer, since which frame is whose can't be told. Guessing by order was rejected, because a wrong placer reads as a fact.

## A dragon's health is its freshest reading

The sidebar, the name tag, the boss bar and the tab list each show the dragon's health: across 28 fights the sidebar's exact value changed every 10 ticks, the name tag's rounded one every 6, the boss bar every 20 and the tab list every 40. So the health is whichever changed last, an exact one first on a tie. Trusting the tab list first was rejected, because it lags the sidebar by up to two seconds. The boss bar is read only once it names the new dragon, since it keeps the old name for up to 21 ticks.

## A dragon's behaviour is composed from traits

What a kind of dragon does is a list of traits, each reading what the API saw and adding attacks, steps, projectiles or debuffs. The Golden Dragon is the common traits plus its own, so adding it changes no feature. Rules that matched only chat lines were rejected, because a debuff may show only in the world or the action bar. An attack the API has no trait for still arrives, named by its callout, when the dragon stops to cast it.

## An attack is a plan of steps, and what flies is a projectile

An attack carries its steps, the ticks at which something is due, and its projectiles, the things in the world. A bolt that hits is a strike, linked to the step it was due at. Hazards, a prediction later landed, were rejected, because a prediction with fields it could not know copied the step and left a feature choosing which to believe. A projectile has an id of the API's own, because the game reuses an entity's id. A chat math question shows as an attack, its steps and its debuff.

## A dive is told by the dragon's fall, and named by where it lands

The server warns of no dive, so the API calls one when the dragon falls at least 0.8 blocks a tick for three ticks, which no turn does. A dive that lands in or beside a purge's zone is that purge. The gate purge lands on the den's spawn but is named for the gate, since a spawn purge reads as a dive at where the dragon spawned. A distance from the altar's frames was rejected, because it missed dives on the altar's edge.

## Places the server does not name are picked by hand

The tab list and sidebar name an area but not the places inside it, such as the Dragon Altar, so those places are boxes picked in the game with the debug build's Zone Picker and kept as constants in the API. A place found from the world, like the altar's frames, was rejected for these, because most of them have no block the API could find.
