# HC prototype vs java.util.HashMap

> **Outdated.** The design (HC) was replaced (`docs/design/03-overflow-cells.md`), and the `build`, `churn` and `iterate` rows for small n are flawed: the same keys every time
> let the branch predictor learn them. See `interim-second-session.md`. All keys were created before the maps
> were filled, which makes hits look better against HashMap than they are in real programs (`lookups.md`, section 2).

Measured on the prototype `proto.Home` (exact iteration order; no trees, null keys, modCount, small-map mode or views), **not** on the full map.
All implementations had a polluted type profile, 8 GB pre-touched heap, G1. ns/op; `build` and `iterate` per entry. Ratio to JDK, lower is better.
Sizes 1500 and 1500000 are just below a resize (load 0.72), the worst case for collisions.

## Lookups

2 forks x 5 x 0.5 s, not interleaved. **Noisy**: many confidence intervals are 20-50%, some more. Treat differences under ~25% as unproven.

| case | JDK | LP | DC2 | HC |
|---|---:|---:|---:|---:|
| getHit INT_RAND 12 | 10.41 | 15.62 (1.50x) | 12.21 (1.17x) | 11.92 (1.15x) |
| getHit INT_RAND 1500 | 14.08 | 23.14 (1.64x) | 14.95 (1.06x) | 14.59 (1.04x) |
| getHit INT_RAND 100000 | 61.38 | 45.31 (0.74x) | 68.01 (1.11x) | 45.98 (0.75x) |
| getHit INT_RAND 1500000 | 135.63 | 75.60 (0.56x) | 157.54 (1.16x) | 95.21 (0.70x) |
| getHit STRING 12 | 16.19 | 25.77 (1.59x) | 18.67 (1.15x) | 17.86 (1.10x) |
| getHit STRING 1500 | 33.77 | 33.54 (0.99x) | 36.77 (1.09x) | 32.89 (0.97x) |
| getHit STRING 100000 | 121.26 | 85.56 (0.71x) | 105.68 (0.87x) | 74.53 (0.61x) |
| getHit STRING 1500000 | 191.14 | 153.18 (0.80x) | 314.57 (1.65x) | 175.88 (0.92x) |
| getMiss INT_RAND 12 | 12.04 | 21.81 (1.81x) | 11.78 (0.98x) | 11.49 (0.95x) |
| getMiss INT_RAND 1500 | 15.31 | 27.38 (1.79x) | 13.42 (0.88x) | 12.30 (0.80x) |
| getMiss INT_RAND 100000 | 35.39 | 23.11 (0.65x) | 21.68 (0.61x) | 21.25 (0.60x) |
| getMiss INT_RAND 1500000 | 59.60 | 71.48 (1.20x) | 41.55 (0.70x) | 34.60 (0.58x) |
| getMiss STRING 12 | 11.82 | 22.53 (1.91x) | 9.93 (0.84x) | 9.40 (0.80x) |
| getMiss STRING 1500 | 23.09 | 26.11 (1.13x) | 21.18 (0.92x) | 20.91 (0.91x) |
| getMiss STRING 100000 | 35.91 | 28.39 (0.79x) | 22.02 (0.61x) | 20.77 (0.58x) |
| getMiss STRING 1500000 | 60.66 | 80.42 (1.33x) | 34.16 (0.56x) | 27.91 (0.46x) |

## Bulk operations

3 alternating rounds; median ratio [lowest-highest round].

| case | JDK | HC |
|---|---:|---:|
| build INT_RAND 12 | 14.61 | 10.56 **0.72x** [0.71-0.89] |
| build INT_RAND 1500 | 17.39 | 31.47 **1.79x** [1.35-2.39] |
| build INT_RAND 1500000 | 187.79 | 216.40 **1.21x** [1.18-1.80] |
| build STRING 12 | 14.89 | 10.23 **0.66x** [0.60-1.03] |
| build STRING 1500 | 17.67 | 29.14 **1.61x** [1.59-2.54] |
| build STRING 1500000 | 192.17 | 230.43 **1.25x** [1.13-1.64] |
| churn INT_RAND 12 | 19.96 | 19.80 **0.90x** [0.84-1.24] |
| churn INT_RAND 1500 | 21.94 | 25.93 **1.14x** [0.99-1.75] |
| churn INT_RAND 1500000 | 251.21 | 336.40 **1.34x** [0.94-1.91] |
| churn STRING 12 | 21.55 | 19.52 **0.87x** [0.80-0.92] |
| churn STRING 1500 | 22.52 | 40.06 **1.98x** [1.49-1.98] |
| churn STRING 1500000 | 353.35 | 365.98 **0.94x** [0.83-1.24] |
| iterate INT_RAND 12 | 2.59 | 1.98 **0.76x** [0.75-0.82] |
| iterate INT_RAND 1500 | 2.57 | 1.59 **0.62x** [0.58-0.69] |
| iterate INT_RAND 1500000 | 33.45 | 13.69 **0.44x** [0.40-0.46] |
| iterate STRING 12 | 2.36 | 1.62 **0.74x** [0.42-0.89] |
| iterate STRING 1500 | 2.45 | 1.54 **0.64x** [0.60-0.66] |
| iterate STRING 1500000 | 21.68 | 10.21 **0.47x** [0.46-0.52] |

## Reading

- Hits: about the same up to 1500 entries, faster from 100k (0.61-0.92x). LP is as fast or faster there but loses badly on small maps and misses.
- Misses: faster nearly everywhere (0.46-0.95x).
- DC2 does not improve hits (0.87-1.65x). Dropped in favour of HC.
- Iteration in HashMap's order: 0.44-0.76x.
- **Weak spot: building maps of 1500+ entries is 1.2-1.8x slower**, and churn ranges from 0.87x to 1.98x. Tiny maps build faster (0.66-0.72x).
- The earlier "build at 0.1x" in `screening.md` was a page-fault artefact, as suspected there.
