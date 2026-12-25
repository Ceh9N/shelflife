# Rules

What ShelfLife decides, and where each rule comes from. **A** marks an
assumption made for this project. A real warehouse has to confirm or replace
it. Values marked as settings can be changed without touching the code.

## Picking order

| Rule | Source |
| --- | --- |
| Units are taken from the batch with the earliest expiry date first (FEFO). | The purpose of the project |
| Batches with the same expiry date go in the order they were received, then by id. | A |
| A pick is made in full or not at all. When there are too few units, nothing is taken and the answer says how many there are. | A |
| One pick may take units from several batches. | A |

## Expiry

| Rule | Source |
| --- | --- |
| The expiry date is the last day the goods may be used. | A |
| A day starts at midnight in the warehouse's time zone, not in UTC or on the server. Setting `shelflife.zone`, default `Europe/Amsterdam`. | Setting, A |
| A batch whose expiry date has passed is never picked. | The purpose of the project |
| A batch can be picked only with at least `shelflife.min-days-left` days left. The default, 0, allows picking on the expiry date itself. | Setting, A |
| A batch that already expired can still be received, so stock matches what is on the shelf. It is never picked. | A |

## Blocking

| Rule | Source |
| --- | --- |
| A batch can be blocked for one of three reasons: `damaged`, `recall` or `quality_hold`. | A |
| A blocked batch is not picked until it is unblocked. | The purpose of the project |
| Only a batch with units left can be blocked, and not twice. Only a blocked batch can be unblocked. | A |
| An expired batch needs no block: it is never picked anyway. Its status stays `expired` even if it is also blocked. | A |
| Every block and unblock is kept, oldest first, and never changed. | A |

## Writing off

| Rule | Source |
| --- | --- |
| Units leave stock without a pick for one of three reasons: `expired`, `damaged` or `recall`. | A |
| `expired` is accepted only for a batch whose expiry date has passed in the warehouse, so the report can be trusted. | A |
| Part of a batch can be written off, never more than it has left. A blocked batch can be written off. | A |
| A write-off is kept with the warehouse's date at the time and never changed. | A |
| The report covers warehouse days, both ends included, at most 366 days. It counts units, not money: ShelfLife has no prices. | A |

## Input

| Rule | Source |
| --- | --- |
| A SKU is 1 to 40 letters, digits or dashes. Case does not matter and it is stored in capitals. | A |
| A lot code is 1 to 40 letters, digits, spaces, dots, dashes or slashes. | A |
| Units are whole numbers from 1 to 1,000,000. | A |
| Each receipt is its own batch, even with a lot code seen before. | A |

## Open questions

1. Does a customer need a minimum number of days left on what they receive?
   If so, how many, and does it differ by product?
2. Is the date on the goods a use-by date, a best-before date or both? Should
   best-before goods be treated differently?
3. When there are too few units, should the pick take what there is and report
   the rest, instead of refusing?
4. Should receiving goods that already expired be refused at the door?
5. Can one lot code arrive twice with different expiry dates? Should that be
   flagged?
6. Is a warehouse always in one time zone, or does one installation serve
   several sites?
7. Which block and write-off reasons does the warehouse use? Does a recall
   need a reference to the supplier's notice?
8. Should an expired batch be written off automatically at a set time, or
   always by a person?
9. Does the write-off report need values, and where would the cost price come
   from?
