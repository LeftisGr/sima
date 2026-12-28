# SIMA protocol, version 1

This is the normative description. `core/` implements it in Kotlin; every other implementation has to reproduce
`docs/vectors.json`. All integers are big endian. Times are seconds since 1970 (UTC), unsigned 32 bit.

## 1. Goals

One SOS must fit in one small radio exchange, survive being carried by strangers' phones, and be impossible to
alter on the way. The protocol does **not** hide a message from other phones with SIMA: a call for help is meant
to be read by whoever can help. It therefore never carries a name, a phone number, free text or a sensitive category.

## 2. Envelope

A link carries `hop (1 byte)` + `raw`. Only `raw` is signed. `raw` is relayed byte for byte.

| Offset | Size | Field |
|---|---|---|
| 0 | 1 | version = 1 |
| 1 | 1 | type |
| 2 | 1 | flags: 1 relay allowed, 2 has position, 4 exercise, 8 position is approximate |
| 3 | 1 | priority 0–3 |
| 4 | 1 | category |
| 5 | 4 | created at |
| 9 | 2 | lifetime in minutes, 1–1440 |
| 11 | 1 | maximum hops, 1–30 |
| 12 | 8 | reference: the incident this message is about, or 0 |
| 20 | 32 | author: Ed25519 public key |
| 52 | 14 | only if flag 2: latitude × 10⁶ (i32), longitude × 10⁶ (i32), accuracy in metres (u16), time of the fix (u32) |
| … | 1 | length of the attributes, 0–32 |
| … | n | attributes: tag (1), length (1), value |
| … | 64 | Ed25519 signature over everything before it |

Smallest message 117 bytes, largest 163. An SOS with a position is 134.

**Message id** = the first 8 bytes of SHA-256(`raw`), signature included. A sender cannot choose it, so nobody can
occupy the id of someone else's message in advance.

Attributes: 1 people (u8), 2 minutes to arrival (u8), 3 response status (u8), 4 cancel reason (u8), 5 floor (i8,
−5 to 120, 0 is the ground floor; since 0.1.2). Unknown tags are kept and ignored.

An UPDATE replaces the previous UPDATE of the same incident, so it repeats what the previous one said and it does not
change: a floor-only update carries the last shared position, a position update carries the last floor.

## 3. Types

| Code | Type | Reference | Priority | Who may send it |
|---|---|---|---|---|
| 1 | INCIDENT | 0 | P0 or P1 | anyone |
| 2 | HAZARD, unverified | 0 | P2 | anyone |
| 3 | SAFE | 0 | P3 | anyone |
| 4 | UPDATE, newer position | incident | P1 | the incident's author |
| 5 | CANCEL | incident, hazard or safe | P1 | the author |
| 6 | RESPONSE | incident | P1 | anyone |
| 7 | CONFIRM, help arrived | incident | P1 | the incident's author |
| 8 | RECEIPT, a device stored it | incident | P2 | anyone |

A type that a phone does not know is relayed, but may not claim P0. A wrong combination of type, reference and
priority is rejected.

Response status: 1 seen, 2 offering, 3 on the way, 4 says they helped, 5 withdrawn.
Cancel reason: 1 by the author, 2 resolved, 3 sent by mistake.

## 4. Categories

`1` SOS. Disaster: `10` earthquake, `11` fire, `12` flood, `13` building collapse, `14` trapped, `15` evacuation.
Medical: `20` heart or breathing, `21` serious injury, `22` unconscious, `23` first aid, `24` medical help.
Other: `40` missing person, `41` road accident, `42` water, `43` food, `44` shelter, `45` other. `0` none.

`30`–`35` are personal safety (violence, attack, threat, danger, stalking). They exist **only on the sender's
phone**. An implementation must send them as `1` and must reject a received message that carries one.

## 5. Keys

Every incident, hazard, safe status, response and receipt has its own new Ed25519 key. UPDATE, CANCEL and CONFIRM are
signed with the key of the message they refer to, and rejected otherwise. Two incidents of one person therefore
cannot be linked through their keys. A signature proves "the same phone as before". It does not prove who that is.

## 6. Receiving

In this order: length, version, structure, field ranges, sensitive category, type rules, signature. Then, with context:

1. Known id: duplicate. The smaller hop count is kept.
2. Over the rate limit of the link (700 at once, then 2 per second): rejected.
3. Expired, or more than 24 hours in the future: rejected. A phone whose own clock is evidently wrong (before
   1 December 2026) skips this rule rather than refuse a real call for help.
4. Not signed by the author, for types that need it: rejected.
5. Store full (600): the least important message from the link that brought most gives way.

Ids of expired and cancelled messages are remembered for one more hour, so that an old copy is not taken for a new one.

## 7. Relaying

A phone passes on a stored message while it has not expired, `relay allowed` is set, and `hop` < `maximum hops`.
It increases `hop` by one. More important messages go first, then newer ones. A CANCEL stops the incident from being
passed on and is itself passed on.

`hop` is outside the signature because every phone has to change it. A hostile phone can lie about it. The effect is
limited to the distance the message travels and to the "through other phones" text; the lifetime is signed.

**Receipts.** After an INCIDENT, a phone waits 3–15 seconds at random and sends a RECEIPT only if it has seen fewer
than 5. So the sender gets "at least N phones" and a crowd does not answer all at once.

**Approximate position**: the centre of a fixed 1 km grid cell. The cell is fixed so that repeated signals from one
place do not average out to the exact spot.

## 8. Exchange between two phones

Over any ordered byte pipe. Frame: type (1), length (2), payload up to 1024 bytes.

| Code | Frame | Payload |
|---|---|---|
| 1 | INV | last (0/1), ids. What I have |
| 2 | GET | ids. What I want of it |
| 3 | MSG | hop, raw |
| 4 | ACK | id, 1 new / 2 had it / 3 rejected |
| 5 | DONE | nothing more to ask for |
| 6 | MISSING | ids that are gone by now |

Both sides send INV first. New messages are pushed for as long as the link stays open. Unknown frames are skipped.
An ACK says that a phone stored the message, never that a person saw it.

## 9. Bluetooth Low Energy

- Service `51a40001-9d3c-4b7e-8f62-5349f0a1c7e4`; write to `51a40002-…`, notifications from `51a40003-…`.
- Advertisement: the service id. Scan response: service data of that same service id (no Bluetooth SIG number needed),
  9 bytes: format and priority (1: high half `2`, low half the most urgent priority or `F`), tag (4), digest (4).
  While the phone has an open call for help that is not about personal danger or discreet, 4 more bytes: the low 32
  bits of that message id. A helper uses the signal strength of that advertisement to walk towards the phone. Readers
  ignore bytes they do not know. 13 bytes plus the 18 of the service id fill the 31-byte scan response exactly. Cost:
  during the call its advertisements are linkable across tag changes, which matters little since the call itself is
  public; a person in personal danger is never made findable.
- Versions 0.1.0 to 0.1.6 sent format 1 instead, as manufacturer data under the test id `0xFFFF`: version `1`, tag,
  digest, priority or `FF`, optional 4 bytes. 0.1.7 and later still read it, never send it. An old phone does not see a
  new one's beacon, but answers when the new one connects.
- The tag is random and changes every 15 minutes. The digest sums up the ids a phone holds: equal digests, no
  connection needed.
- The phone with the lower tag connects. If nothing happens for 4 seconds the other one does.

## 10. Other transports

- **Wi-Fi Aware** (Android phones that have it): messages of up to 255 bytes, so one envelope fits in one.
- **Same Wi-Fi network**, no internet needed: `_sima._tcp` over mDNS, then section 8 over TCP.
- **SMS**: plain text to chosen contacts. Not part of this protocol; phones do not read SMS.

The id is the same on every transport, so a message that arrives twice counts once.

## 11. What an attacker can do

| Attack | Outcome |
|---|---|
| Change a position or category on the way | Rejected, the signature breaks |
| Cancel someone else's call | Rejected, wrong key |
| Send an old call again | Rejected after expiry; a duplicate before it |
| Flood | Slowed per link; the sender's own messages give way first. Many devices at once can still fill the store |
| **Send false calls** | **Possible.** There is no authority without a server. The app calls responders and hazards unverified |
| **Read positions nearby** | **Possible** for anyone with a compatible receiver. That is why sending is always a person's action and the position can be approximate or absent |
| **Jam Bluetooth** | **Possible**, like any radio |

## 12. Changes

A receiver rejects an unknown version. New types, categories, attributes and frames can be added within version 1;
codes are never given a new meaning.
