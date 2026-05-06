# 🚦 Syncro: Traffic Flow Control Game

## Story

In the auspicious town of Lockendalia, the mayor realized that his city was in need of major traffic reforms.

Bary, the childhood friend of the mayor, is the lucky businessman who won the public tender for organizing the brand new corssroad system.

I knew I should’ve just opened a bakery,” he muttered someday in his office.

Suddenly across the table, the mayor of Lockendalia—once his childhood friend, now a man carrying the full weight of an increasingly chaotic city—sighed.

“You said you understood ‘modern traffic theory.’”

“I do,” Bary replied defensively. “In theory.”

That was the problem.

Bary and Lockendalia are in a dire situation, so the aspiring chief traffic controller is now frantically looking for a right person to help him with his task:
**synchronizing and optimizing traffic across a growing city**.

Fortunately, he remembered his friend—someone who had probably already managed to get an IT degree.

After days of pleading and promises you finally agree and follow Bary into some strange underground facility.

"I believe in you." said Barry as he invites in the secret city control room.
"Otherwise I will be laid off." he thought.

## Concept

In *Syncro*, you manage a dynamically growing city where vehicles move between homes, workplaces, and other destinations. Instead of directly controlling roads, you influence traffic flow through **traffic light systems, automation upgrades, and infrastructure optimization**.

The challenge is to reduce congestion, prevent gridlocks, and maintain smooth traffic during peak hours.


## Instalation

TO DO

```bash
make
```

## Gameplay

### Traffic Light System

Players can upgrade and modify intersections:

1. **No traffic lights**
   - Full manual conflict resolution at intersections

2. **Fixed-time signals**
   - Simple cycle-based traffic control

3. **Inductive loop detectors**
   - Detect presence of vehicles waiting

4. **Traffic cameras**
   - Detect exact queue lengths for smarter control

### Intersection Automation Upgrades

- **Phase Skip**
  - Skips empty signal phases automatically

- **Priority Mode**
  - Emergency vehicles (e.g. ambulances) get instant green light
  - Other traffic is temporarily blocked
  - Mismanagement leads to penalties

- **Greenways**
  - Synchronize multiple intersections into coordinated corridors
  - Enables smooth platoon traffic without stopping

### Global Upgrades

- **Patient Drivers**
  - Vehicles avoid blocking intersections and reroute instead of gridlocking
  - Delays gridlock and helps recover from critical situations

### Infrastructure Upgrades

- Increase road speed limits
- Improve overall traffic throughput

## City Simulation

### Day/Night Cycle

The city operates in a time-based cycle:

- **07:00 – 09:00** → Morning rush hour
- **14:00 – 16:00** → Midday traffic (school, errands)
- **17:00 – 20:00** → Evening rush hour
- **Night** → Low traffic / system reset phase



### Vehicle Generation System

- Each vehicle is assigned a **home location**
- Cars travel daily between home and destinations
- New cars are introduced every night

To maintain realism:
- Distribution is **probabilistic but consistent**
- Certain districts become naturally more dense over time

Optional system:
- “Car dealerships” visually spawn new vehicles at the end of the day

## City Growth System

- The city expands dynamically as population increases
- Traffic complexity grows with expansion
- Central districts evolve into high-density zones
- City redevelopment events may occur:
  - Temporary construction zones
  - Infrastructure redesign (e.g. residential → office zones)

## Destination System

Each vehicle receives a destination when entering the road system:

- Residential homes (garages)
- Parking lots
- Building-specific parking (e.g. underground garages)

Destination selection depends on:
- Time of day
- Building type probability
- Global spatial probability map

Route planning uses the **A\*** pathfinding algorithm.

## Events System

Random events impact gameplay:

  - Emergency vehicles
  - Severe penalties if delayed

  - Road accidents
  - Temporary road closures

Players can respond using upgrades:
- Emergency priority systems
- Accident clearing services

## Greenways System

Greenways are optimized traffic corridors:

- Vehicles travel in **platoons**
- Traffic lights synchronize across multiple intersections
- Vehicles maintain continuous movement without stopping

Result:
- Higher throughput
- Reduced congestion
- More efficient long-distance traffic flow

## Statistics & Visualization

Real-time performance metrics:

- **Control Delay** – average time lost in traffic
- **Queue Length** – vehicle buildup at intersections
- **Throughput** – number of vehicles passing through
- **Volume/Capacity Ratio** – efficiency of intersections

Displayed as a live in-game graph.


## Intersection Types

Roads are limited to two directions (bidirectional lanes).

Supported intersections:

- **X Intersection (4-way)**
- **T Intersection (3-way)**
- **Roundabouts**

Traffic light modeling:

- X intersections: 4 signal states
- T intersections: 3 natural states (or approximated as X for simplicity)
- Roundabouts: no traditional signals, flow-based control

Special focus is placed on designing intersections compatible with **Greenways**.

## Routing

- Vehicles use **A\*** pathfinding
- Route decisions are influenced by:
  - Destination probability
  - Traffic congestion
  - Time-of-day weighting

## Other info

### Project Status

Early development / design phase.
Core systems are still being implemented.

### Inspiration

- Mini Motorways (visual style + simulation feel)
- Traffic engineering systems
- Real-world adaptive traffic control

---

### Authors

***Adam Haddob***

***Adam Maleszka***

***Maciej Pietrzyk***
