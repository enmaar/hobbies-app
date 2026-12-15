# Sample story: the Lantern Road (synthetic, G14 literary sample)

**Synthetic world only.** This is the made-up realm of the P5-01 test fixture (`app/src/debug/.../SyntheticWorld.kt`):
the Lantern Road, the hermit at the river ford, the bridge-or-ford choice and the sealed gate that only the bridge
branch reveals. The three side titles are invented works; the hero **Ilse** and her companion **Cinder** are made up.
Nothing here is the owner's real story, library or hero. Tone: **dark epic** (D341). Rules: [STYLE_GUIDE.md](STYLE_GUIDE.md).

The node ids below are the fixture's names (`M1` … `T3`); the build maps each section to its minted `snd_` id.

| Node | Arc | Kind | Needs | Introduces |
|---|---|---|---|---|
| P0 | main | prologue legend | - | - |
| M1 | main | panels | - | fact Lantern Road; choice bridge / ford |
| T1 | side: *The Clockwork Orchard* (invented manga, mystery) | chapter | media 10 % | fact Hermit of the ford |
| M2 | main | panels | M1, fact Hermit | - |
| T2 | side: *Saltwind* (invented audiobook, sea adventure) | chapter | fact Lantern Road | - |
| T3 | side: *Nine Bells* (invented anime, ghost story) | chapter | - | - |
| M3B | main, ford branch | panels | M2, pick "ford" | - |
| M3A | main, bridge branch | panels | M2, pick "bridge" | fact Lantern Road v2 (sealed gate) **locked until read** |
| M4A | main, bridge branch | panels | M3A | - |

---

## P0. Prologue legend (shown for titles finished before `storyFrom`, grants nothing)

> It is told that before the road had a name, a traveller walked it with a lamp that would not go out. Where she
> stopped, people built a lantern post. Where she fell, they built nothing at all, and the grass there still grows
> grey. No one remembers her face. Everyone remembers the light.

---

## M1. The last lit post (main arc, panels)

### Prose version

The ninth lantern on the road died while Ilse was still looking at it.

It did not gutter. It did not flicker. One moment it was burning, a small brave flame in a cage of black iron; the next
it was a cold glass eye, and the dark came in around it like water closing over a stone. Somewhere behind her, back
toward the villages, a dog stopped barking.

"Nine," said the toll-woman at the crossroads. She did not look up from her fire. "Last winter it was two. The winter
before, none."

Ilse set her pack down. Cinder, small enough still to ride on it, pressed his nose against her neck and did not make a
sound. He had learned, in the weeks since she found him half-frozen under a cart, that some silences were safer.

"Who tends them?"

"No one, now. The road tends itself, or it did." The toll-woman finally raised her eyes: one clouded, one sharp. "You
want to know why they go out. Everyone who stops here wants to know. Most of them go on to the river and ask the old
man at the ford, and most of them come back. Some of them take the bridge instead, because it is faster. Those, I do
not see again."

"Is that a warning?"

"It is a toll. I have told you something true. That is the price of the road, girl: truths, coming and
going." She turned back to her fire. "Bridge or ford. Choose before the tenth goes out."

Behind them, far down the road, the tenth lantern was already burning low.

### Panel script

| # | Picture (for the artist / art route) | Caption | Lines |
|---|---|---|---|
| 1 | Wide, night. A long road of iron lantern posts across black moorland; most lit, one in the middle just dying. A small figure with a pack stands below it. | The ninth lantern dies while Ilse watches. | - |
| 2 | Close: the cold glass of the dead lantern, frost spreading on it. A small fox-like kit peeks from the pack. | - | - |
| 3 | A crossroads fire. An old toll-woman, one eye clouded, wrapped in layered shawls. Ilse kneels opposite. | - | toll-woman: "Nine. Last winter it was two." |
| 4 | Same, tighter on the toll-woman's sharp eye. | - | toll-woman: "Some take the bridge. Those, I do not see again." |
| 5 | Ilse's face, firelit, jaw set. Cinder's ears flat. | - | Ilse: "Is that a warning?" / toll-woman: "It is a toll." |
| 6 | Wide again, from behind Ilse: the road splits, a stone bridge glinting to the left, a dark river path to the right. Far off, the tenth lantern is low. | Bridge or ford. Before the tenth goes out. | - |

**Facts introduced:** *Lantern Road* (v1): an old road of lantern posts that crosses the realm; its lanterns are going
out one by one. **Choice:** bridge or ford (owner picks; changeable until M3 is opened).

---

## T1. The orchard that kept time (side adventure of *The Clockwork Orchard*, chapter)

The orchard grew on the hillside above the river, and every tree in it ticked.

Ilse heard it before she saw it: a thousand small clicks in the wind, like rain that had learned to count. The apples
were brass. The leaves were thin copper, green with age, and when the wind turned them they chimed against each other
in a sound that set Cinder's fur on end.

A boy was sitting under the oldest tree, winding it with a key as long as his arm.

"Don't stop me," he said, without turning around. "If I stop, it stops, and if it stops, my mother stops."

Ilse crouched beside him. The key was warm. The boy's hands were raw, the knuckles split, and there were grooves worn
into the bark where his fingers had gripped the same place for years.

"How long have you been winding it?"

"Since the lanterns started going out." He swallowed. "The man at the ford said the orchard keeps the hours for the
whole valley. Said if the hours stop, everyone in the valley stops with them. My mother's in the valley."

"The man at the ford," Ilse said slowly. "What else did he say?"

"He asked me a question. He only ever asks questions." The boy's voice cracked. "He asked me what I would give to keep
her. I said anything. He said then I already knew the price, and he went back to his river."

Cinder slid off the pack and walked, very carefully, to the trunk of the tree. He put his nose to the bark and sniffed,
and then he did something Ilse had never seen him do: he bared his teeth at it.

She looked closer. Under the copper leaves, the branches were not wood. They were bone, polished and old, wrapped in
brass wire. Small bones. Many of them.

"Who planted this orchard?" she asked.

"No one knows. It was always here."

"Then who wound it before you?"

The boy did not answer. His hands kept turning the key. Above them, a brass apple fell, rang once against a root, and
went still, and somewhere in the valley below a single window went dark.

Ilse took the key from him. It was the hardest thing she had done since she had started walking, because he fought
her, and because she was not sure she was right. The ticking slowed. The leaves stopped chiming. The orchard held its
breath.

Nothing in the valley went out.

The boy stared down the hill, at the windows still lit, at the smoke still rising from his mother's chimney. Then he
looked at the tree, and at the bones under the wire, and he began to cry: not with relief, but with the slow
understanding of how many years he had given to a lie.

"The man at the ford," Ilse said, "did not tell you the orchard would stop the valley. He asked you a question, and you
answered it yourself."

She left him the key. She did not tell him what to do with it. When she looked back from the road, he was sitting
under the tree with the key across his knees, not winding it, and the orchard was silent for the first time in years.

**Fact introduced:** *Hermit of the ford*: an old man keeps the river ford and answers every question with a question;
people leave him believing they were told something they only told themselves.

---

## M2. The man who asks (main arc, panels)

### Prose version

The ford was wider than it had any right to be, a slow black sheet of water with stepping stones that sank a finger's
width each time a foot touched them. On a flat rock in the middle sat the hermit, fishing with no hook.

"You are the one who took the key from the orchard boy," he said.

"Is that a question?"

He smiled for the first time. It did not improve his face. "You learn quickly. Good. The road needs people who learn
quickly, now that it is going dark. Do you know why it is going dark?"

"You're going to ask me."

"I am going to ask you," he agreed, "what a lantern is for. Not what it does. What it is for."

Ilse thought of the toll-woman's fire, and the orchard boy's raw hands, and the dead glass eye of the ninth post.
"So that someone else can find the way after you."

The hermit's line went taut. Something under the water pulled, hard, and then let go.

"Then ask yourself," he said, very softly, "who is left to come after."

### Panel script

| # | Picture | Caption | Lines |
|---|---|---|---|
| 1 | A wide black river under low cloud; a line of sinking stepping stones; an old man on a flat rock, fishing. | The ford. | - |
| 2 | Ilse on a stone mid-river, the stone sinking under her boot. Cinder balanced on her shoulder. | - | hermit: "You took the key from the orchard boy." |
| 3 | The hermit's face, deeply lined, a thin unpleasant smile. | - | Ilse: "Is that a question?" |
| 4 | Close on his empty, hookless line in the water. | - | hermit: "What is a lantern for?" |
| 5 | Ilse, eyes lowered, remembering: small inset images of the toll fire, the boy's hands, the dead lantern. | - | Ilse: "So that someone else can find the way after you." |
| 6 | The line snaps taut, something huge and pale moving under the black water. | - | hermit: "Then ask yourself who is left to come after." |

---

## T2. What the sea gave back (side adventure of *Saltwind*, chapter)

The Lantern Road ended at the sea, or seemed to. The last post stood on the shingle with its feet in the surf, and its
light was the only one still burning for a mile in either direction.

A fishing town clung to the cliffs behind it, all salt-white walls and black nets. The people there did not look at
the lantern. They looked at the water.

"The tide's been giving things back," said the harbour master, a broad woman with a voice like a dropped anchor. She
led Ilse down to the waterline in the grey dawn. "Things we lost. Boats. Nets. Rings. Last week, my brother's coat."

"Your brother?"

"Drowned eleven years ago. Coat came in folded. Dry." She did not look at Ilse. "Yesterday, his boots."

Cinder would not go near the waterline. He sat on the shingle and shivered, though the morning was not cold.

That night Ilse sat beneath the last lantern and watched the sea. Near midnight the tide turned, and with it came a
procession of small things, washed up in a neat line along the stones as if laid out by a careful hand: a child's
wooden horse, a bundle of letters tied with ribbon, a fiddle with no strings. And at the end of the line, a lantern:
iron cage, cold glass, exactly like the posts on the road.

She picked it up. It was heavy with water, and inside the glass, where the flame should be, something moved.

It was a face. It was the face of the harbour master's brother, or it had been once; it looked at her from inside the
glass with an expression of terrible patience, and its lips shaped one word over and over.

*Light.*

Ilse understood then what the sea was doing. It was not giving things back. It was trading. Everything it returned,
it returned in exchange for something on the shore, and the thing it wanted most was the last burning lantern at the
end of the road.

In the morning she told the harbour master. The woman listened without speaking, then walked down to the water with
her brother's coat over her arm and threw it as far into the surf as she could. Then the boots. Then, one by one, the
others came down from the cliffs with what the sea had returned to them, and gave it all back.

The tide went out and did not come in again that day. When it finally returned, it brought nothing at all, and the last
lantern on the shingle burned a little brighter.

The harbour master stood beside Ilse a long time after the others had gone.

"He was a good man," she said. "He'd have hated being a price."

**Uses fact:** *Lantern Road* (v1). (No new fact: the sea's trade stays a side-story detail.)

---

## T3. The ninth bell (side adventure of *Nine Bells*, chapter)

In the chapel on the hill there were nine bells, and every night one of them rang by itself.

The village below kept count. Eight bells had rung, on eight nights, and on each of those nights someone in the village
had died in their sleep: peacefully, the healer said, with their eyes closed and their hands folded, as if they had
been expecting it.

Tonight was the ninth.

Ilse climbed the bell tower an hour before midnight. The stairs were narrow and cold, and Cinder pressed against her
legs the whole way up. At the top the bells hung in two rows, eight of them still swinging very slightly although there
was no wind. The ninth was silent, and smaller than the others, and very old.

A girl was sitting beneath it.

She was perhaps twelve, in a nightgown, barefoot on the frozen boards, and Ilse could see the stone wall through her.

"You're not from here," the girl said.

"No."

"Good. Then you can't be the one." She looked up at the ninth bell. "It's my bell. I rang it when I was alive, every
evening, to call the shepherds in before dark. Then the fever came and I didn't ring it, and the shepherds stayed out,
and three of them didn't come back. So now I ring them. All of them. One for each."

"Eight people have died."

"Eight people were ready," the girl said. "I ask them first. I always ask." Her voice wavered. "But tonight is mine. I
have to ring my own bell, and there is no one left to ask. I don't know if I'm ready."

Ilse sat down beside her on the cold boards. She did not try to touch her. After a while Cinder crept forward and lay
down against the girl's translucent knees, and although he must have felt nothing there, he stayed.

They talked until midnight about small things. Sheep. The colour of the hills in spring. The name of the healer's dog.
When the hour came, the girl stood, and reached up, and touched the rope of the ninth bell with one finger.

"Will you tell them," she said, "that I called everyone in?"

"I will."

The bell rang once, clear and small, and the tower was empty except for Ilse and her companion. No one in the village
died that night, or after. In the morning the eight bells hung perfectly still, and the ninth had cracked straight
through.

---

## M3B. The river's price (main arc, ford branch, panels)

*Shown only if the owner picked "ford".*

### Prose version

Ilse crossed the ford at dusk, and the river took its price on the seventh stone.

It did not take her. It took the light. Her small lamp, which had not gone out in rain or wind since she left home,
hissed once and died, and in the sudden dark she heard the hermit laugh from somewhere behind her: a dry, tired sound.

"Now you know," he called. "Now you know what it is like on the road."

She stood on the sinking stone with Cinder's heartbeat hammering against her neck and the black water rising past her
ankles, and she did not move. She waited until her eyes knew the dark. Then she saw them: the stones ahead, faintly
silver, lit from below by something pale and vast that swam beneath the ford and had always swum there.

It was not a monster. It was a lantern, the oldest one, drowned at the bottom of the river, still burning after all
these years under the weight of the water. Its light was so faint that only someone with no lamp of their own could
see it.

She crossed by that light alone. On the far bank she turned, and the hermit was standing on his rock, fishing line
slack, watching her with an expression she could not read.

"Who drowned it?" she called.

He took a long time to answer, and for once it was not a question.

"I did."

### Panel script

| # | Picture | Caption | Lines |
|---|---|---|---|
| 1 | Dusk at the ford, Ilse mid-river, her lamp hissing out in a curl of steam. | The seventh stone. | - |
| 2 | Total dark, only Ilse's eyes and Cinder's eyes catching faint light. | - | hermit (off-panel): "Now you know what it is like on the road." |
| 3 | Below the water: a vast pale light, a drowned iron lantern on the riverbed, wrapped in weed. | - | - |
| 4 | Ilse stepping stone to stone, lit silver from beneath. | She crosses by a light only the lightless can see. | - |
| 5 | The far bank; she turns. The hermit on his rock, line slack. | - | Ilse: "Who drowned it?" |
| 6 | Close on the hermit, the smile gone. | - | hermit: "I did." |

---

## M3A. The bridge of tolls (main arc, bridge branch, panels)

*Shown only if the owner picked "bridge". Introduces the second version of the Lantern Road fact, which stays locked
(spoiler wall) until this node is opened.*

### Prose version

The bridge was older than the road, and it had a keeper.

He stood at the far end in grey armour that had rusted into one piece with his body, a visor with no eyes behind it,
and a hand held out, palm up. On the stones at his feet lay the things people had paid him: knives, rings, a child's
shoe, a single grey braid of hair.

"Toll," he said. The voice came from everywhere in the armour at once.

Ilse had nothing left that she could spare. She told him so. The keeper's hand did not move.

"A truth, then," he said. "The old woman takes truths. So do I."

She gave him one: that she was afraid. The keeper considered it, then shook his head. "Everyone is afraid. That is
worth nothing on this bridge."

She gave him another: that she did not know why she was walking the road, only that she could not stop. The hand
closed, slowly, and the keeper stepped aside.

Beyond the bridge the road ran on, straight and dark, for a long way. At the end of it, where the last lantern should
have been, there was a gate. It was carved from one block of grey stone, taller than the toll-woman's house and three
times as wide, and it was sealed with iron bands. Every lantern Ilse had ever seen on the road pointed toward it.

"The road was never meant to go anywhere," the keeper said behind her. "It was meant to keep something in."

### Panel script

| # | Picture | Caption | Lines |
|---|---|---|---|
| 1 | A stone bridge over a gorge; at the far end, a rusted armoured figure with an open palm. Offerings at his feet. | The bridge was older than the road. | keeper: "Toll." |
| 2 | Ilse, empty hands spread. | - | Ilse: "I have nothing left." |
| 3 | The keeper's eyeless visor, close. | - | keeper: "A truth, then." |
| 4 | Ilse, quiet, looking down at Cinder. | - | Ilse: "I don't know why I walk the road. Only that I can't stop." |
| 5 | The keeper's gauntlet closing; he steps aside. | - | - |
| 6 | Full-page wide: the dark road running to a colossal sealed stone gate, every distant lantern leaning toward it. | - | keeper: "The road was meant to keep something in." |

**Fact v2 introduced (locked until M3A is opened):** *Lantern Road*: the road ends at a sealed gate; its lanterns were
built to keep something in, not to light a way.

---

## M4A. What the gate remembers (main arc, bridge branch, panels)

### Prose version

Ilse slept against the gate that night, because there was nowhere else to sleep.

She dreamed of the traveller from the old story: the woman with the lamp that would not go out. In the dream the woman
stood where Ilse stood now, before the gate, with her lamp held high. Behind the stone, something breathed.

The traveller did not open the gate. She set her lamp down against it, and walked back down the road, and every few
miles she stopped and built a post and hung on it a little of the light she carried. By the time she reached the place
where the grass grows grey, she had nothing left to carry at all.

When Ilse woke, Cinder was standing between her and the gate, every hair on end, growling at the stone. Frost had
crept from the iron bands in the night, in the shape of long thin fingers. They had stopped a hand's width from her
face.

Down the road, the tenth lantern was out.

### Panel script

| # | Picture | Caption | Lines |
|---|---|---|---|
| 1 | Ilse asleep against the colossal gate, tiny in the frame. | - | - |
| 2 | Dream, softer colours: a hooded woman with a blazing lamp before the same gate. | It is told that she never opened it. | - |
| 3 | Dream: the woman hanging light on a new post, the road behind her already lit. | - | - |
| 4 | Dream: the woman, empty-handed, lying in grey grass. | - | - |
| 5 | Waking: Cinder bristling, frost fingers reaching from the iron bands, stopped near Ilse's face. | - | - |
| 6 | Far down the road, a single dead lantern. | The tenth is out. | - |
