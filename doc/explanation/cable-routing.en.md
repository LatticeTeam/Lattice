# Cable Connections and Routing Proposal

One nine-core cable occupies a single `Line` in Lattice, with one route and two external ends. The consuming mod, such as KuaYue, owns the internal wiring, pin assignments and continuity. The same model represents a cable, a duct or a continuous tray compartment.

## Connecting and placing lines

`LineNetwork` stores lines and physical connections for one server dimension. A mod can choose how much of the installation to expose to the player.

| Operation | Behaviour |
| --- | --- |
| Bind a device at a distribution frame | The mod can create a hidden line with an empty route and connect the two ends to the device and frame |
| Place a physical line | Installation leaves two loose ends. Players can label them before connecting them |
| Fit a branch clamp | Mount an attachment with an interface at a material distance. The mod defines power or signal transfer |
| Unplug an end | Release the mating pair while retaining the line, path and ends |
| Cut a line | Keep the outer interfaces and their connections. Give the cut two new loose ends |

A device ID and a local socket name identify a device port. Ends and taps have their own stable identities. A `Label` stores text and host-defined fields. Lines, ends and markers can carry separate labels. Duplicate labels are allowed and changing a label leaves connections intact.

## Sharing a path

`slots` counts independently routed lines that can run side by side. A nine-core cable can have zero slots. A two-slot metal duct can have its own labels and interfaces while carrying two cables.

A `Section.Run` records world-space geometry and optional support anchors. A `Section.Pass` references another line by ID, start and end distance, and slot. A line can alternate between direct and shared intervals, run in reverse, nest several levels deep and reuse slots on adjacent intervals. Path continuity, cyclic dependencies and slot conflicts are checked before committing.

From A, a cable follows the ground for 6 m, crosses a wall for 4 m, enters a duct at its 32 m mark and leaves at 8 m. A suspended section adds another 8 m, making 42 m in total. A cut at 18 m along the cable falls at 32 − (18 − 10) = 24 m along the duct. The pieces retain 18 m and 24 m of material. Other lines in the duct stay in place.

## Fixed inserts

```java
var span = Line.create(carrierType, radius, route).withSlots(1).enclosed();
var insert = new LinePreset(0, LinePreset.Mode.FIXED,
        sections -> Line.create(conductorType, 0, sections));
network.install(span, List.of(insert));
```

Install the carrier and its fixed insert in one edit. A single slot has index 0. The carrier renders the enclosed interval when you call `enclosed()`. On the server, use `fixedInsert(span.id(), 0)` to read the conductor and `reshape` to update several spans and their inserts together. Remove the whole carrier to release the fixed insert and its joints.

## Two-ended attachments

Install a fitting on a fixed conductor. This example occupies the interval from 9 to 11 blocks in slot 0, centred 10 blocks from A. Leave room for a piece of wire on each side.

```java
var device = Line.Attachment.inline(deviceType, 0, 10, 2);
var fitted = network.attach(span, device);
var station = network.path(span.id()).project(contactPoint);
var wire = network.fixedInsertAt(span.id(), 0, station);
var restored = network.detach(fitted, device);
```

The carrier keeps its identity. The fitting owns the closed interval where the wire lookup returns empty. Its two interfaces mate with separate pieces in A-to-B order. The host defines transmission between them. Each edit publishes one change. Use the latest carrier and attachment snapshots after a reshape. Centres follow relative distance and fitting lengths stay constant. Register the carrier with `LineViews.registerInline` to receive `INLINE` marks while a device is installed. The line save format is version 3.

## Block trays and automatic pulling

Blocks provide a line template per compartment using the NeoForge capability in `LineBlocks`. The host requests installation on placement or first use. Loaded sections with matching specifications and aligned openings form one line. A straight run needs only the two endpoint samples. Simple trays can supply templates from block state.

For tray changes, see [Tray Bends, Cable Exits and Slopes](../guides/line-trays.md).

On physical removal or replacement, the host asks `LineBlocks` to release the affected interval. Occupants keep their existing geometry, length and connections. Chunk unload preserves installation records.

`LinePull` finds a shortest available route from an entry to the receiver through lines with capacity, joined openings and taps. Crossings, common supports and proximity alone leave lines independent. The host can check material requirements after preview. Installation rechecks capacity and retains the actual intervals traversed.

## Sampled line data

Register each `LineData` channel during common setup on both sides. A line can hold multiple independent channels. Here each continuous visit to an X/Z chunk holds sixteen two-bit ice grades in four bytes. Temperature uses a one-block step along the whole line and defaults to 20.

```java
var ice = LineData.register(ResourceLocation.parse("example:ice"),
        LineData.packed(16, 2).track(carrierType, 32).persistent().synchronizedToClient());
var heat = LineData.register(ResourceLocation.parse("example:heat"),
        LineData.perLength(1, 8).defaultValue(20).persistent());
```

`packed` divides each visit by arc length. `Part.visit()` distinguishes repeated visits to the same chunk. `perLength` measures from A across chunk boundaries. Each cell belongs to the chunk containing its midpoint. Only the last cell can be short. Samples use 1–32 bits. A part releases its packed values when all slots return to default.

```java
var grades = network.data(line.id(), ice);
grades.set(2.5, 3);
int grade = grades.get(worldPoint);
grades.visit(from, to, (part, slot) -> {
    double distance = part.distance(slot, part.random(slot).nextDouble(.1, .9));
    if (distance < Math.min(from, to) || distance > Math.max(from, to)) return;
    if (part.get(slot) > 0) {
        part.set(slot, 0);
        part.signal(1 << slot);
    }
});
```

This example assumes at least 2.5 blocks of cable and both distances on the line. `visit` includes the cells containing both endpoints in travel order. The extra distance check clears only the reproducible random points actually crossed. Check `part.loaded()` to restrict edits to loaded areas.

Call `network.forEachDue(ice, level.getGameTime(), part -> { ... })` to run a simulation. The example schedules each loaded chunk once every 32 game ticks. The host controls when to call, how to update samples and whether to account for time skipped. Direct access works independently of scheduling.

Persistent channels use the dimension's separate `lattice_line_samples` storage. Labels and plug edits preserve samples. Replacing a resolved path or removing a line clears the affected values. Use a new channel ID for changes to the layout.

On the client, `ice.client(lineId, path)` reads watched values using the complete centreline in server order. Synced channels batch changes per chunk at tick end. Each visit can hold up to 512 KiB of synced values. Large batches split into pages. Read `part.flags()` before the client tick ends for the bitwise union of `part.signal` flags. Saves and initial snapshots contain only current values.

## Local queries and verification

The spatial index follows the chunks touched by a line. The centreline of a 10 km horizontal run from (0.5, 0.5) to (6000.5, 8000.5) crosses 876 chunks. Coverage also accounts for radius. Picking or cutting in the middle uses saved geometry. The host can subscribe to committed edits and query contact intervals for a moving collector.

Development runs provide `/lattice_cable demo 18` for the 42 m cut and `/lattice_cable ground 12` to preview 12 blocks of ground routing ahead. Both commands create temporary previews.

## Cabinet entries and cable management

A block receives the cable type, plug family, approach face, local hit position and optional socket name through `LineEntry.CAPABILITY`. The cabinet returns a socket and local waypoints leading to it. Resolve the path in the direction of travel, install the line and connect the end to its socket. A host can designate one edge as a `LineEntry.Lane` to pass through a shared guide and slot.

When installing a device, register each `LineSocket` with `LineNetwork.installSocket`. Supply the socket address, accepted fitting ID, world-space seating point and outward normal. Set the matching `Line.End.fitting` on each plug. The rack uses RJ45 for Ethernet and LC for fibre. The network checks the fitting when connecting. Unplugging keeps the fitting on the cable. Keep sockets registered across chunk unloads and call `removeSocket` when dismantling the device.

The test cabinet has one vertical `Line` with 36 slots on each side. Each module has two banks of six sockets per side. Three stacked modules share the guides. Each strand leaves the guide at its socket height. The optional world-space offset on `Section.Pass` translates the whole interval in blocks. The offset survives reverse pulls, cuts and guide removal.

## Rendering lines and labels

Opt public cable types into `LineViews.register` during common setup. During client setup, register the jacket and label renderers with `LineRenderers`. Extend `DefaultLineRenderer` for custom jackets and sleeves. Use `DefaultLabelRenderer` for crosshair selection. A nearby end or tag takes precedence over the cable name. The server shares local geometry and visible text while retaining custom fields and device socket identities.

Opt socket families into `LineViews.registerSockets` and register a `DefaultInterfaceRenderer` for each matching ID with `LineRenderers.registerInterface`. Override `socket` and `plug` independently. Empty sockets remain visible. Connecting and disconnecting updates occupancy on the plug and panel.

Straight cable runs merge before instancing. Cables and fittings share unit models. Each instance stores a local affine transform in 12 floats, plus tint and light. To import a NeoKuayue-style cache, pass column-major 4×4 matrices and one raw brightness value from 0 to 15 per instance to `Mesh.instances`.

The client selects the available `LineRenderBackend` with the highest priority. The Create adapter submits to Flywheel when visualization is active in the current world (priority 100). With Flywheel off or core installed alone, the built-in OpenGL backend batches instances by section (priority 0). Switching releases the previous backend's instances and reuses the cached transforms.

In the `contentTesting` client, open Functional Blocks in Creative mode to find racks, Ethernet reels, fibre reels and tags. The sample diameters are 6.8 mm for Ethernet and 3 mm for fibre at one metre per block.

- Use the reel on each endpoint in sequence. Stacked rack modules use the cabinet guides. Sneak and use the reel in the air to cancel the first pick or, when idle, cycle through straight, suspended, ground, conduit and tray modes. For tray pulls, select the two openings.
- Rename a tag at an anvil. Use it on a plug or its flag to change just that end. Sneak and use the tag to remove the flag. Markers along the jacket can be added and removed independently.
- Each labelled end has a double-sided flag behind the strain relief. It extends above a horizontal cable or to the side of a hanging plug. Read the number up close or aim at it to see the full text. The flag stays on the plug when disconnected.
- The full installation test uses 21 racks across three rows, 72 sockets per rack and 756 inter-rack cables. Each rack connects to both neighbours. The first and last racks share a return path in dedicated slots along the U-shaped overhead tray.
