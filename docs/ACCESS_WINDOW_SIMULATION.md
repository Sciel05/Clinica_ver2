# Simulation: doctor access ending 7, 30 or 90 days after a visit

Run on 1 January 2027. **This is a simulation with made-up visits, not clinic data.** It compares the three settings
with each other. It does not predict how many records a real clinic would expose or how many follow-ups it would block.

## Question
Access that stays open longer exposes more records. Access that closes sooner can stop a doctor who still needs the
record. How much of each does 7, 30 and 90 days give?

## How it works
`AccessWindowSimulationTest` creates three years of visits for one doctor, lets the first two fill up, and measures the
third. Whether a record is open is decided by the application's own rule (`CareLink.opensRecord`), not by a copy of it.
Each pattern is run 10 times with fixed random seeds, so anyone repeating it gets the same numbers.

```
cd backend
./mvnw test -Dtest=AccessWindowSimulationTest      (results: target/access-window-simulation.csv)
```

Two things are measured:
- **Records open:** how many different patients' records the doctor can open on an average day.
- **Unbooked follow-ups blocked:** the patient comes back (or calls) and nobody has put the follow-up in the system. Is the record closed?

## Follow-up patterns
How soon patients return decides the result, so three patterns are used.

| Pattern | Based on | Days until follow-up (share) |
|---|---|---|
| Short | **Our assumption**, for short illnesses | 7 (35%), 14 (35%), 28 (30%) |
| Schwartz | Schwartz et al. 1999: 1 week to over 1 year, 12 and 16 weeks most common | 7 (5%), 28 (15%), 56 (15%), 84 (25%), 112 (25%), 182 (10%), 365 (5%) |
| Welch | Welch et al. 1999: 1 month to over 1 year; 2, 3 or 6 months most common | 30 (10%), 61 (25%), 91 (30%), 183 (25%), 365 (10%) |

**The percentages are ours.** The abstracts give the range and the most common intervals, not the shares. Both studies
are from the United States, from 1999, and describe the interval the physician *recommended*, mostly for older or
long-term patients.

Also assumed: 5 new patients per weekday, a 60% chance of another visit after each one, 10% of first visits cancelled,
and patients returning up to 7 days earlier or later than planned.

## Results
Average of 10 runs, lowest and highest run in brackets.

| Pattern | Access ends after | Records open on an average day | Unbooked follow-ups blocked | Booked follow-ups blocked |
|---|---|---|---|---|
| Short | 7 days | 105 (101-110) | 79% (77-80) | 0% |
| | 30 days | 203 (197-208) | 10% (9-11) | 0% |
| | 90 days | 394 (388-403) | 0% | 0% |
| | never (the old rule) | 2,970 | 0% | 0% |
| Schwartz | 7 days | 117 (111-122) | 98% (97-98) | 0% |
| | 30 days | 288 (275-300) | 85% (83-86) | 0% |
| | 90 days | 653 (631-676) | 42% (38-44) | 0% |
| | never | 2,962 | 0% | 0% |
| Welch | 7 days | 117 (111-119) | 100% | 0% |
| | 30 days | 293 (281-300) | 94% (94-95) | 0% |
| | 90 days | 672 (650-690) | 50% (49-52) | 0% |
| | never | 2,960 | 0% | 0% |

"Never" keeps growing with every year of use. It is shown for the third year only.

## What it shows
- **Any limit helps a lot.** With 90 days, 77 to 87% fewer records are open than with no limit.
- **7 and 30 days expose less than 90**, by about 73 to 83% and 49 to 56%, but block most unbooked follow-ups unless patients return within a month.
- **90 days sits right on the edge of a "come back in 3 months" follow-up** (91 days). Patients a few days early get through, patients a few days late do not.
- **Booking the follow-up removes the problem under every setting**, because a visit opens the record from 7 days before it. The setting only matters when nothing is booked.

## What it does not show
- The real numbers of any clinic. The patient numbers, the chances and the percentages above are assumptions.
- How often doctors need a record without a booked visit, for example for a late laboratory result. We found no source for it.
- That 90 days is the right choice. It supports keeping 90 over 7 or 30 if unbooked follow-ups are common, and a shorter window if the clinic always books them.

## Sources
- L. M. Schwartz, S. Woloshin, J. H. Wasson, R. A. Renfrew, H. G. Welch, "Setting the revisit interval in primary care," *J. Gen. Intern. Med.* 14, 230-235, 1999. [Abstract](https://link.springer.com/article/10.1046/j.1525-1497.1999.00322.x) read.
- H. G. Welch, M. K. Chapko, K. E. James, L. M. Schwartz, S. Woloshin, "The role of patients and providers in the timing of follow-up visits," *J. Gen. Intern. Med.* 14, 223-229, 1999. [Abstract](https://link.springer.com/article/10.1046/j.1525-1497.1999.00321.x) read.
