# Signal Control — Component Deep Dive

> Type signatures, interface definitions, and invariants live in `specs/core_architecture.md`.
> This file explains the *why* and *how*: design rationale, algorithm logic, failure modes, and
> what the player experiences when the system works or breaks.

---

## What signal control is for

The player's core loop is traffic management — but raw traffic management is just staring at
numbers. Signal control is the mechanism that turns observation into intervention. By upgrading an
intersection's sensor tier, adjusting cycle lengths, and drawing greenways, the player translates
pattern recognition ("the north approach always backs up during morning rush") into concrete
improvements ("give the north phase more of the cycle").

The progression from `ManualControl` to `TrafficCamera` is a capability unlock: each tier reduces
the attention burden. A player managing four intersections manually is doing the computer's job;
a player who has unlocked `TrafficCamera` on busy nodes is spending their attention on greenways,
events, and the next nightly expansion instead. Signal control is the economy of player attention.

---

## Why the prior design was broken

The feature replaced a design where signal state lived inside `TopologyIntersection`: a
`currentPhaseIndex` integer and a `phaseElapsedTicks` counter. Three problems made this
unworkable:

**Topology was not topology.** `TopologyIntersection` is derived once at `City.create()` and is
supposed to describe road geometry that never changes — which paths physically exist, where they
conflict. Embedding runtime signal state made the struct mutable, broke snapshot immutability, and
meant the simulation had to copy intersection records every tick.

**Duration lived in the wrong place.** `SignalPhase.greenDurationTicks` put timing inside the
phase definition. Changing a phase duration required touching the topology, which is supposed to be
immutable. It also made the split fractions impossible to compute — you could not ask "what
fraction of the cycle does phase N get?" without summing all durations, and you could not change
one without rebalancing the others.

**Phase sets were wrong.** X-intersections had two phases (N/S and E/W pairs), T-intersections
had two phases, and every internal path belonged to exactly one phase. The correct model allows a
path to appear in multiple phases, and the correct throughput-maximising design gives X-intersections
four phases and T-intersections three.

---

## Three components, no shared mutable state

The replacement separates concerns into three independently operating components. No component
shares mutable state with another. All state lives in three `SessionState` maps keyed by
`IntersectionId`.

```
SplitProvider       reads  IntersectionControl + approach queues
                    writes CameraObservationState / InductiveLoopCacheState (returned, stored by engine)
        ↓
PhaseScheduler      reads  (cycleLength, split, PhaseSchedulerState)
                    writes PhaseSchedulerState + SignalOutput
        ↓
VehicleMovementEngine  reads  SignalOutput.currentPhase
                       never reads nextPhase or nextPhaseIn (reserved for future features)
```

`SplitProvider` does not need to know how the scheduler tracks position. `PhaseScheduler` does not
need to know which tier produced the split or why. `VehicleMovementEngine` does not need to know
what split is in effect or when the next phase starts. This separation means each component is
fully unit-testable with synthetic inputs.

---

## Phase design: input-priority scheme

### Why the old phase partition was wrong

The original X-intersection had two phases: {N→*, S→*} and {E→*, W→*}. This groups paths by
which chords cross, but it has a severe throughput problem. If a queue on the N approach contains
vehicles with different destinations (N→W, N→S, N→E), only the sub-queue whose destination is in
the current phase can proceed. Half the N-approach queue waits for the "wrong" sub-phase even
though the intersection is physically clear in their direction.

### Input-priority: one phase per input arm

The correct model gives each phase exclusive priority to one input arm. All paths from that arm —
to any other arm — proceed together. This drains the entire N-queue at full throughput during phase
N, regardless of destination mix.

For an X-intersection this yields four phases (N, W, S, E). For a T-intersection with one missing
arm this yields three phases. Both intersection types share the same construction logic.

### The bonus right-turn

Each phase also includes one bonus path: the right turn from the input arm immediately
counter-clockwise of the prioritised arm (N=0, W=1, S=2, E=3 in CCW order, so CCW-prev of N is
E). This bonus never conflicts with any own-phase path because both paths share the prioritised
arm as an endpoint on the CCW circle — two chords sharing an endpoint cannot cross.

The bonus adds throughput for a movement that would otherwise have to wait an entire phase. For
T-intersections where the CCW-previous arm is the missing arm, the bonus becomes the reverse
straight-through from the opposite arm — always available and always conflict-free by the same
shared-endpoint reasoning.

### Phases as a non-partition

Because the bonus right-turn path (e.g. E→N) appears in two phases (E's own phase, and N's phase
where E is the CCW-previous), a path can be green during multiple phases. This is not an edge
case to be worked around — it is a deliberate design. The fair-share attribution formula (see
below) accounts for multi-phase paths correctly: a path served by two phases gets half-credit in
each, so neither phase's split is inflated by the shared path.

The coverage invariant — every internal path in at least one phase — is enforced at construction
time by `TopologyBuilder.buildIntersectionPhases()`.

---

## The cycle-position model

### The key insight

Instead of counting elapsed ticks in the current phase (`ticksInPhase` counting up from 0 to
`greenDurationTicks`), the scheduler stores a single **normalised position in the whole cycle**:
`cyclePhase ∈ [0.0, 1.0)`. This value advances by `1/cycleLength` each tick and wraps at 1.0.
Phase boundaries are the cumulative sums of the split fractions: phase 0 occupies `[0, s₀)`,
phase 1 occupies `[s₀, s₀+s₁)`, and so on. The active phase is whichever interval `cyclePhase`
currently falls in.

### Why this is robust

A tick-counting model has a fundamental problem: when any parameter changes, you must remap the
current position. If `greenDurationTicks` for the active phase shrinks below `ticksInPhase`, the
counter is now invalid. If you add a phase, the boundary accounting breaks. The cycle-position
model has neither problem:

- **Split changes** (every tick for InductiveLoop): `cyclePhase` is unchanged. The boundaries
  recompute from the new split. The active phase is re-derived from the current position. No
  remapping. If the new split gives zero width to the current phase, `cyclePhase` is already at
  or past that boundary and the next phase becomes active naturally.

- **`cycleLength` changes**: `cyclePhase` is a fraction — it has no units. Changing from 60 to
  120 ticks does not shift the normalised position at all. Subsequent ticks advance by `1/120`
  instead of `1/60`; the remaining time in the current phase doubles. The active phase is
  unchanged. The player experience is: "the cycle I was in continues, but slower."

Both robustness properties hold simultaneously, which matters because `InductiveLoop` changes
split every tick while the player can change `cycleLength` at any time.

### Single-phase intersections

Roundabouts always have one phase with all ring paths green. With `split = [1.0]`, `cyclePhase`
advances through `[0.0, 1.0)` and wraps, but the phase index is always 0. `nextPhaseIn` is set to
`Int.MAX_VALUE` — the hint value for "never switches." The engine never calls `PhaseScheduler` with
a meaningless split; the scheduler handles this without special-casing.

---

## SplitProvider: from demand to split

### Per-tier split computation

`ManualControl` produces a degenerate split: all zeros except `split[activePhaseIndex] = 1.0`.
With this split, `cyclePhase` advances through `[0.0, 1.0)` but always finds phase `k` as the
active phase because it covers the entire interval. The player's selection is respected
instantaneously on the next tick.

`FixedTime` returns `playerSplit` directly (or equal split if empty). The player authors the
fractions via a future slider; the scheduler cycles through them deterministically.

`InductiveLoop` and `TrafficCamera` both derive split from vehicle demand at the intersection's
approach queues — but by different measurement methods.

### Queue-based demand

Demand is not measured from raw vehicle counts on approach edges. It is measured from the
**approach queue**: the connected run of slow vehicles (velocity ≤ 1) at the front of each
approach edge, within 1 cell gap of each other. This is the set of vehicles that are actually
waiting for the intersection — not vehicles that happen to be somewhere on the approach road.

For each vehicle in the queue, `remainingRoute[1]` gives the internal path they intend to use.
This is the correct signal: the intersection needs to give green time to the phases that serve
the paths these vehicles are actually waiting to enter, not to the approach directions in the
abstract.

### Fair-share attribution

Given per-path demand `demand(p)`, the problem is to find a split such that the effective green
fraction for each path is proportional to its demand. For paths exclusive to one phase the solution
is trivial. The interesting case is a shared path (e.g. E→N in both phase E and phase N).

The fair-share formula divides each path's demand equally among the phases that serve it:

```
phaseDemand[i] = Σ_{p ∈ phases[i].greenPaths} demand(p) / |I(p)|
```

where `|I(p)|` is the number of phases containing path `p`. The split is then
`phaseDemand[i] / Σ phaseDemand[j]`.

This is correct because: for an exclusive path (|I(p)| = 1), its full demand flows into its
phase. For a shared path (|I(p)| = 2), half its demand flows into each hosting phase. The
effective green fraction `G(p) = split[i] + split[j]` is proportional to `demand(p)` when the
other paths in phases `i` and `j` are balanced — which holds for the symmetric intersection
designs used in Syncro. The formula requires no iterative solver and no per-intersection tuning.

### TrafficCamera caching

`TrafficCamera` is expensive to compute correctly — accurate queue counts every tick would
re-scan all vehicles every 5 ticks. The camera refreshes its demand cache every
`trafficCameraUpdateIntervalTicks` ticks and uses the cached values in between. This is stored in
`CameraObservationState` within `PhaseSchedulerState` so it survives across ticks without
additional data flow.

---

## Phase stability

### The instability problem

Without any stabilisation, `InductiveLoop` would flicker pathologically. Binary demand flips
entirely in one tick — one tick N has demand, the next E has demand, so the split boundaries
teleport from `[1,0,0,0]` to `[0,1,0,0]`. Even though `cyclePhase` advances smoothly, the
index it lands in changes every tick. The visual result is phases changing multiple times per
second, which is meaningless to the player and unphysical.

### Mechanism 1: rolling average (InductiveLoop only)

`SplitProvider` maintains a ring buffer of the last `inductiveLoopHistorySize` raw split vectors
for each `InductiveLoop` intersection (stored in `InductiveLoopCacheState`). It passes the
element-wise mean to `PhaseScheduler` instead of the raw split. This limits boundary drift to
at most `1/historySize` per tick: even if demand flips entirely, it takes at least 3 of 5 ticks
for the dominant phase to lose its majority in the averaged split. The scheduler's `cyclePhase`
advances through most phase intervals in far fewer ticks than that, so the phase remains stable
during brief demand fluctuations.

This is a tier-specific fix applied only in `SplitProvider`. It does not affect `ManualControl`,
`FixedTime`, or `TrafficCamera` — those tiers produce deliberate, player-authored or
less-volatile splits that must not be smoothed.

### Mechanism 2: minimum green time (all tiers)

`PhaseScheduler` enforces a minimum hold before any phase switch: it will not switch from the
current phase until `ticksInCurrentPhase ≥ round(minGreenFraction × cycleLength)`. This is a
universal invariant across all tiers — even `FixedTime` can produce rapid split changes if the
player is actively adjusting sliders.

The threshold is a **fraction of `cycleLength`**, not a fixed tick count. At `cycleLength = 60`
and `minGreenFraction = 0.10`, the minimum is 6 ticks. At `cycleLength = 120` it is 12 ticks.
The proportion of the cycle protected from premature switching is constant regardless of the
player's configuration.

### Zero-split bypass

The minimum green check has one bypass: if `split[currentPhaseIdx] == 0f`, the current phase has
no allocated time and a switch is immediate regardless of `ticksInCurrentPhase`. This is not an
exception to the invariant — a phase with zero split was never "started" in any meaningful sense.
The bypass is what makes `ManualControl` feel instantaneous: switching from phase 1 to phase 2
produces `split = [0,0,1,0]`, which zeros out the current phase 1, triggering the bypass on the
very next tick. Player intent is always respected without minimum-green delay.

### Combined behaviour for InductiveLoop

Brief fluctuation (1–2 ticks): the averaged split barely moves; `cyclePhase` is nowhere near
the new dominant boundary.

Moderate fluctuation (3–4 ticks): the averaged split shifts the dominant boundary; minimum green
prevents the switch until the hold has elapsed.

Sustained demand shift (5+ ticks): the averaged split fully reflects the new dominant direction;
`ticksInCurrentPhase` has exceeded `minGreenTicks`; the switch occurs cleanly.

The resulting experience: phases hold for a perceptible window, transitions are proportional to
traffic load, and there is no per-tick flickering at any tier.

---

## Go-on-red

Vehicles check the current phase before entering an intersection's internal path. If the path is
not in `currentPhase.greenPaths`, the vehicle stops before the stop line (`cell == 0` of the
internal path) — unless it is committed.

A vehicle is committed if `velocity − gap_to_stop_line ≥ goOnRedVelocityThreshold`. At the default
threshold of 2: a vehicle approaching at velocity 3 with 0 cells of gap has `3 − 0 = 3 ≥ 2` and
enters on red. A vehicle at velocity 2 with gap 1 has `2 − 1 = 1 < 2` and stops.

This rule reflects real traffic: a driver who physically cannot stop safely does not. It prevents
the NS model from producing teleportation stops where a fast vehicle jumps from inside the
intersection to cell 0 in one tick. The threshold is a `BalanceConfig` constant so it can be
tuned without touching the movement code.

`SignalOutput.nextPhase` and `nextPhaseIn` are intentionally not read by `VehicleMovementEngine`
in this branch. They are published to the UI (future: countdown timer) and reserved for
anticipatory braking (issue #19), where the VME will begin decelerating before the red phase
starts rather than stopping at the line.

---

## Greenway interaction

Greenways coordinate signal cycles across multiple intersections so vehicles traveling at design
speed find green at each hop. The coordination mechanism is `cyclePhase` offset baking — each
non-root member intersection is assigned a `cyclePhase` value such that its green phase aligns
with the time a vehicle departing the root would arrive.

The formula is:

```
cyclePhaseₖ = (cyclePhase₀ + Bₖ[pₖ] − B₀[p₀] − Tₖ/C) mod 1
```

where `B[p]` is the cumulative split boundary for the through-phase, `Tₖ` is the cumulative road
travel time from root to member `k` (stored as `GreenwayNode.travelTicksFromRoot`), and `C` is
the shared `cycleLength`.

**`PhaseScheduler` has no greenway awareness.** It advances `cyclePhase` as-is every tick. All
greenway coordination is performed by app-layer action handlers (`DrawGreenway`,
`SetGreenwayCycleLength`) that write the baked offsets into `PhaseSchedulerState.cyclePhase`.
This keeps the scheduler a pure, simple function.

When the player changes `cycleLength` for a greenway, `SetGreenwayCycleLength` recomputes all
non-root offsets using stored `travelTicksFromRoot` and the new C. The root's `cyclePhase` is
unchanged; it is the phase origin.

For `InductiveLoop` or `TrafficCamera` members of a greenway: adaptive split shifts the through-
phase boundary `B[p]` over time, making the baked offset approximate. This is intentional. The
player's choice to use adaptive timing on a greenway member trades exact coordination for
cross-traffic responsiveness. Vehicles may occasionally catch a brief red; the greenway still
significantly improves coordination versus no greenway.

---

## Failure modes

**Phase never advances (player confusion):** If `cycleLength` is very large (player-set or
greenway-inherited) and the split is not extreme, the minimum green tick count grows proportionally,
so transitions feel slow but correct. The failure case is `ManualControl` with the player
forgetting to switch. This is intentional: ManualControl is the starting tier — its limitation is
the game's motivation to upgrade.

**All-zero demand (InductiveLoop with no traffic):** `SplitProvider` falls back to equal split.
All phases get equal time. No phase has `split == 0f`, so minimum green applies normally. The
intersection cycles harmlessly through all phases with equal green time. No freeze, no deadlock.

**Phase flicker visible at very short cycleLength:** At `cycleLength = 15` and
`minGreenFraction = 0.10`, the minimum green is only 1–2 ticks. The 5-tick averaging provides
independent smoothing. But a player who sets a 15-tick cycle on an InductiveLoop intersection is
working with a very short loop — fast cycling is the intended behaviour at that setting. This is
not a bug.

**Vehicle committed at a green-to-red transition:** The go-on-red threshold handles this for
vehicles at the stop line. For vehicles already inside the intersection when the phase changes,
the gate check only fires at `cell == 0` of the internal path — a vehicle at cell 1 or later is
never re-gated. It continues to the exit node regardless of the phase that became active after it
entered. This is correct and matches real-world behaviour.

**Floating-point accumulation in `cyclePhase`:** `cyclePhase` accumulates `+1f/cycleLength` per
tick. Over a 100-day session at 480 ticks/day and `cycleLength = 60`, accumulated error is under
0.003 — less than 0.2 ticks of position error. This is negligible relative to phase boundary
granularity and requires no periodic correction.
