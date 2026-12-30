# Tray Bends, Cable Exits and Slopes

When integrating a block with the [Lattice line system](../explanation/cable-routing.md), **determine the space occupied by installed lines before shaping the shell**. `LineBlocks` installs and releases compartment paths. The host mod supplies the opening policy, shell model, placement interaction and collision shape.

## Keep an existing outlet when a straight tray becomes an elbow

A line enters from the left and leaves the end of a straight tray on the right to reach a device. Replace that end with an upward elbow. The left and top faces need full tray openings. The right face needs an exit for the existing line. New lines can turn upwards while the original line keeps its length, position and connections.

| Opening | How to size it | When to close it |
| --- | --- | --- |
| Tray connection | Aligned openings on adjacent compartments define the shared cross-section | Recheck the face after removing or turning the adjacent tray |
| Cable exit | Use the position, angle and outer diameter of the line crossing the wall | An automatic shell closes the hole only when the last line using it leaves |

1. Record which lines leave each compartment before changing the bend. Use `LineNetwork.nearby` to collect candidates, then check intersections with the wall. A line grazing the outside stays separate.
2. Call `LineBlocks.remove` for the old compartment to retain the shape of its occupants. Change the block state and call `LineBlocks.install` for subsequent pulls. Preserve records on chunk unload.
3. Combine the connection opening and the occupied exits on each face. Use the same opening positions for the shell and collision model. When multiple slots share a centreline, supply the physical offsets or reserve one hole for the group.
4. After moving, reconnecting or cutting a line, check which material still crosses the wall. An unplugged end can still occupy a hole. If a new divider would pinch the line or the shell requires predefined openings, retain the original layout and ask the player to adjust it.

## Proposed 45° tray

Create's chutes provide a useful example of choosing a shape from neighbouring blocks and caching selection and collision shapes separately. See `ChuteItem`, `ChuteBlock` and `ChuteShapes` in Create 6.0.10-280. A tray accepts pulls from either end. Slope direction describes its geometry.

A single placement can check and reserve two vertically adjacent cells. For an eastward rise, supply the same compartment in both cells using these local coordinates. Each triple is X, Y, Z relative to the lower northwest corner of its own block.

| Position | Entry | Exit |
| --- | --- | --- |
| Lower block | West centre `(0, 0.5, 0.5)` | Top centre `(0.5, 1, 0.5)` |
| Block directly above | Bottom centre `(0.5, 0, 0.5)` | East centre `(1, 0.5, 0.5)` |

The halves meet at the centre of a shared face, which lets `LineBlocks` find the next section. The centreline advances one block horizontally and rises one block, using √2 blocks of material. A stepped collision approximation can follow the slope while material accounting uses the actual centreline.

For verification, add a horizontal block at each end. Pulling from either end should follow the same path, about 3.414 blocks long. Removing the slope should leave the installed line in place. Keep existing exits at the slope transition using the same opening rules as for an elbow.
