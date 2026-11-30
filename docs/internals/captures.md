# Captures

How the mod records what the server showed, and how a recording becomes a test that holds no one's name. Recording one is in [operations/captures.md](../operations/captures.md).

## A capture is a recording of what the features saw

The capture records events as they were posted, and a test replays them through the same game logic the player runs, so nothing stands between a capture and a test that could drift from the real input. A test that built its own events was rejected, because it would test the author's idea of a closed server.

## A data type is an event or a raw record, never both

Nobody can design an event for data they have not seen, so the recorder also writes everything else the server sent, as raw records, and the first capture of a screen shows what its event must carry. A feature that needs that data promotes it to an event. Two producers for one type were rejected, because a test could then pass on data the player's game never builds.

## A capture also holds what the API was fed, and the API's tests replay it

Beside the events and raw records, a capture keeps a journal of each observation the mod handed the API's feed, in order, with the wall time the clock read, and a test of the API hands them back. A translator that rebuilt the calls from the raw records was rejected, because each area of the API would need its own, and it had already drifted from what the player's game feeds. The events and raw records stay for the features not yet on the API.

## A journal record is named for what was seen, and declared once

Each kind of observation is one declared type, named for what the game showed, such as chat or the tab list, never for the area that reads it, since one chat line serves every area. Its line is written and read back strictly from that one declaration. Writing each record's encoder and decoder by hand was rejected, because the two had to agree and nothing checked that they did.

## A journal says what each area covers, and a replay follows each

The feed hands an area only what its watch asked for, and an area that stops watching clears what it saw, so the journal writes down each area's watch by its name whenever one changes, and a replay fails where an area stopped and its own still watches. One watch for the whole feed was rejected, because an area stopping under another's overlap left it unchanged. A developer can record wide to hold what any reader would be fed. Feeding everything in every capture was rejected, because a contribution would cost the player frames.

## A journal says when the feeds were fed before it

A capture can start long after the API was first fed, and what the API read then is not in the journal. So the journal opens by saying whether the feeds were handed anything before it, and a replay treats what the API read from the world as missing until the world next changes. Handing the API's state to the journal at the start was rejected, because the clock's history, the altar's blocks and an attack already called out each need a copy or a scan on the player's frame.

## An API fixture is the journal, from the last change of world

An API fixture holds only the journal. A cut keeps it from the last change of world before its window, or from its start, through whole ticks, so it holds everything the API reads from the world since then. The API's own counters, the ids of its dragons, attacks and projectiles and its diagnostics, run on across a warp in play and restart with the journal, so a replayed id can be lower. Keeping the events and raw records was rejected, because no test read them, and opening the window with what stood before it lost the clock's rate.

## A run of quiet ticks is written once

A cut writes a run of ticks that differ in nothing but the tick and the game time as one record, and the replay hands every call back. Doing it as the capture is written was rejected, because the wall time moves every tick in play, so only runs a replay made up ever qualify, and a capture never reaches git.

## A journal record only gains fields that may be missing

Committed fixtures are read by every later build, so a field may be added to a journal record only as optional, with a default that means it was not recorded, and is never removed, renamed or given a new meaning. Anything else is a new format number, with a converter and a fresh review of the transcripts it changes. A test reads each kind as its first format wrote it. Reading unknown fields leniently was rejected, because a field no redaction rule knows would then reach a fixture.

## A fixture is an excerpt with a transcript

Only an excerpt of a capture goes in git, as a feature's fixture, with player names and their chat replaced. The transcript beside it is the expected result, written as a player would describe it, so a reviewer who knows the game can judge it without reading the code.

## A line carries the client tick that posted it

A line's time can't tell ticks apart: two events 49 ms apart can be one tick, and two 1 ms apart can be two. Grouping a replay by time therefore merges and splits ticks, and a transcript shows a HUD the player never had. So each line carries the tick that posted it, and the replay ticks once after that tick's events.

## The recorder ships and runs only for a contribution

Developers' accounts can't reach all of the server, so players record it for them, and the recorder ships in the jar a player installs. It runs only for a contribution the player accepted, or in the debug build. While none runs it costs a frame one check, and the file is redacted before it leaves the machine. Recording reads game state on the client thread, so writing, redacting and uploading happen on other threads.

## A capture is redacted by rules that say where a name sits, and typed chat fails closed

A fixture goes into a public repository, so a capture is rewritten to hold no player name and no typed chat. A missed name leaves the machine, and a word taken for a name changes what the server sent, so each rule says where in a text a name sits. Typed chat fails closed: whatever follows the first colon of a line is typed, unless the line is indented or spoken by one of the server's own characters, as its lines with a colon almost always are. Needing a known name was rejected, because a speaker no other line names kept both name and words.

## Each journal record has a redaction rule, and one without fails

The feed is handed plain text, so each kind of journal record is redacted by the rule of the event it mirrors, read on that text, and the player's own name always becomes an alias. A record of a kind with no rule, or with a field its kind lacks, stops the cut and fails the fixture check. Scrubbing it like a raw record was rejected, because that scrub leaves typed chat in place.

## A name beside a color code is read as the game shows it

The text the feed is handed can still hold color codes, right before a name or between its letters. So a journal record's rule reads its text as the game shows it, and each replacement lands on the letters it covers in the recorded text, which keeps its codes, and the fixture check reads a fixture the same way. Dropping the codes was rejected, because a replay would then hand the API text the player's game never feeds it.

## Fixtures are checked for names two ways

Raw captures never reach git, so a check against the names in local captures guards only the machine that cut the fixture. So the fixture is also read as if it were a capture, and a name in any place a rule knows holds one must be an alias. That check runs in CI too, and catches a fixture edited by hand.

## A packet archive keeps every frame of the developer's own sessions

The journal holds what the API was fed, as text filtered by what it watched, so data nobody watched for, as block breaks once were, meant playing the live server again. So the debug build also keeps every frame the server sends on a connection the developer opens, from the login on, and an agent decodes it later for whatever a feature turns out to need. Feeding the journal everything was rejected, because a contribution would cost the player frames and every record would need a redaction rule.

## The archive is debug only and never leaves the machine

An archive holds everything the server sent, other players' names and chat included, so it is written only by the debug build, under the game folder, and is never uploaded, committed or cut into a fixture. A fixture still comes from a capture. Redacting the archive was rejected, because a redaction rule knows where a name sits in text the mod reads, not in every field of every packet.

## The archive keeps bytes, not decoded packets

Each frame is copied as the decoder receives it, decrypted and decompressed, before its packet id is read, and the reader decodes it later with the game's own codecs, after rebuilding the registries from the configuration frames the archive also holds. Decoding while recording was rejected, because it costs the network thread work per packet and a printed form answers only what its printer foresaw. So an archive reads only on the Minecraft version that recorded it.

## Arrival and handling are recorded apart

A frame arrives on the network thread, but the client handles it on its own thread at the start of a later frame, before that frame's ticks, and handles a bundle's packets together. So when the client handles a packet, the archive adds a note with the frame's number, the client tick and its place in that tick. A packet handled on the network thread or dropped gets no note. Stamping a frame with the tick it arrived on was rejected, because it puts a packet on a tick it did not take effect on.

## A packet is linked to its frame before the client can see it

The network thread links a packet to its frame before the packet enters the client's queue, and the client passes over a link it never matched, counting one lost note for it. Linking after the packet was queued was rejected, because the client could handle it in between, and its link then blocked the notes of every later packet in the connection.

## A full archive queue drops frames and says so

The network thread only checks a frame against the queue's budget, copies it and queues it, and one writer thread compresses with the gzip the platform ships and writes. Past 64 MiB of frames and their records, play frames and notes are dropped uncopied and a gap record counts them, while configuration frames are always kept, since every later frame needs them to decode. Blocking the network thread was rejected, because a stall there freezes the game, and an unbounded queue because a slow disk would fill memory.

## A session rolls into parts that each read alone

A session is cut into parts of 256 MiB of records, and each part starts with the configuration frames it needs, so the reader opens any part alone. When a part opens, archives are deleted, oldest first, until they and the new part at its full size fit in 2 GiB, and the developer is told in game when that deletes a part of their own session. Stopping at a cap was rejected, because the rest of a session on the live server would be lost, and reading a session's parts together because a deleted part would leave the rest unreadable.

## A note that misses its part is marked in both parts

A part can close before the client handles its last frames, so their notes land in the next part. The part that closed ends with a mark saying so, and the next part holds notes whose frames it lacks, so a tick search of either part fails where it meets the boundary. Holding a part open until its notes came was rejected, because a packet the network thread handles never gets one.

## A failed archive stops and says so at once

A write that fails stops the archive, and the developer is told in game the moment it happens, with the file that keeps what came before, and the frames that follow are no longer copied. Keeping the session on after a failure was rejected, because it spent the network thread's time on frames no file would hold, and telling only when asked because a developer would learn of it after the session was over.

## A search fails when it could have missed a packet

A packet search that comes up empty must mean the packet is not there. So the reader fails, and says why, when its range holds a gap, a frame it could not decode or the archive's damaged end, unless the agent accepts a partial answer. A frame that follows a configuration the archive lacks in part is never decoded with the registries from before it, since their numeric ids could be wrong while the output looked right.

## A search by entity needs the packet that added the entity

An entity packet names its entity only by id, so a search by entity type learns each type from the packet that added it, and a part after the first reads the parts before it for the entities alive when it opened. When a gap or a missing part could have hidden a spawn, a packet in range about an unknown entity fails the search. Carrying the live entities into each part was rejected, because the writer would decode packets, which the archive leaves to the reader.

## The reader joins frames to notes in two passes side by side

A note can trail its frame by any distance, and a part the client never handled has no notes, so the reader reads each part twice at once, one pass for frames and one for notes, and joins them in frame order. Its memory then stays the same however large the part. Holding each frame until its note came was rejected, because a part with no notes held all of its 256 MiB.
