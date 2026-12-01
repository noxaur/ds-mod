# Packet archive

What the debug build keeps of every packet the server sends in the developer's own sessions, and how it is searched. Captures, which features and contributions record, are in [captures](captures.md).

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
