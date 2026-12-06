# Design — Ad Performance Aggregator

Java 21, Maven, no runtime dependencies (JUnit 5 for tests only).

## Data facts that drive the design

Measured on `ad_data.csv`:

- 1.04 GB, 26,843,544 data rows, only **50** distinct `campaign_id`s.
- CRLF line endings, no malformed rows.
- `(campaign_id, date)` repeats about 3,000 times, so rows are independent facts, not one row per campaign per day.
- `total_impressions` per campaign is about 1.37 × 10¹⁰, more than `int` can hold, so every sum is a `long`.
- The top CTRs differ only after the 4th decimal (all display as `0.0275`), so ranking must use exact values.

## Pipeline

```
CLI ─► CsvHeader ─► FileChunker ─► N × ChunkWorker ─► merge ─► Ranker ─► CsvReportWriter
                    (byte ranges)  (FileChannel buffer
                                    → RecordParser
                                    → HashMap<String, CampaignAccumulator>)
```

| Component | Responsibility |
|---|---|
| `AdPerformanceAggregator` | Entry point. Maps outcomes to exit codes and prints the run summary (time, rows, skipped rows, peak heap). |
| `cli.CliParser` | Parses `--input`, `--output`, `--threads`, `--help` and checks that the paths are usable. |
| `ingest.CsvHeader` | Reads the header (UTF-8 BOM, LF/CRLF), finds the columns by name, and gives the byte offset of the first data row. |
| `ingest.RecordParser` | Parses one line directly from bytes into an `AdRecord`, a `BlankLine` or a `RowError`. |
| `FileChunker` / `ChunkWorker` | Split the data section into N byte ranges aligned to line starts (see Parallelism). Each worker reads its range with positional `FileChannel` reads into one reusable buffer (1 MiB by default; a constructor parameter, so tests use 1–64 bytes). A line that crosses the buffer edge is moved to the front before the next read. |
| `Aggregator` | Reads the header, runs one worker per range on a fixed thread pool, and merges the per-worker maps and row counters (`ParseStats`) in file order. |
| `CampaignAccumulator` | Per-campaign `long` sums: impressions, clicks, spend in micros, conversions. Additions are overflow-checked: a total that no longer fits in a `long` throws `TotalOverflowException`, naming the campaign and the total, and the run fails with exit 1 instead of wrapping around. Merging the workers' totals is checked the same way. |
| `Ranker` | Top 10 by CTR (descending) and by CPA (ascending, conversions > 0), with exact `BigInteger` comparison and a `campaign_id` tie-break. |
| `CsvReportWriter` | Writes `top10_ctr.csv` and `top10_cpa.csv` with `BigDecimal` `HALF_UP` formatting, via a temp file and an atomic move. |

## Key decisions

- **Streaming, constant memory.** The file is never loaded whole. Memory is about threads × buffer size plus one accumulator per campaign.
- **Bounded line length.** A line that doesn't fit the buffer doubles it, up to 1 MiB. A longer line is skipped as `LINE_TOO_LONG`, so a file without newlines can't exhaust the heap.
- **Byte-level parsing.** No CSV library and no `String.split`. Numbers are parsed straight from bytes. The only `String` per row is the `campaign_id`.
- **`HashMap<String, CampaignAccumulator>` per worker.** There are 50 campaigns, so plain code wins over a custom hash table. Workers own their maps, so no locking is needed, and the maps are merged at the end. If the benchmark shows the per-row `String` matters, this is the first thing to revisit.
- **Parallelism.** `--threads` accepts 1 to 64; anything else is a usage error (exit 2). The limit is fixed rather than based on the core count, so the same command behaves the same on every machine. The default is the number of CPU cores, at most 64. `--threads 1` runs the same code path with one range.
  - The data section is cut into N equal byte ranges. Each cut is moved forward to just after the next `\n`; a cut that already follows a `\n` stays. So every line belongs to the range it starts in.
  - When one line covers several cuts, the resulting empty ranges are dropped. That's why there can be fewer workers than `--threads`, for example on a tiny file.
  - This is correct only because fields can't contain newlines (quoted fields are rejected).
  - Results are identical for every thread count: sums are exact integers, and the row counters and samples are merged in file order.
- **Failure handling.** If one worker fails (I/O error, or a total that overflows), the other workers are interrupted, all are waited for, and the first error is reported with exit 1.
  - Interrupting a worker that is reading closes the shared `FileChannel`, so the other workers then fail with `ClosedChannelException`. Those secondary errors are never reported: failures are taken in completion order, and nobody is interrupted before the first one is taken. A test checks this. Nothing is written, because the result files are only written after a complete aggregation. Overflow while merging the workers' totals fails the same way.
- **Exact arithmetic.** Counts are `long`. Spend is a `long` in micros (USD × 10⁶). Sums don't depend on thread order. `BigDecimal` is used only for the final CTR/CPA formatting.
- **Locale-independent output.** Values are formatted with `BigDecimal.toPlainString()`, never `String.format` with the default locale (`vi_VN` would print `0,0275`).
- **Peak memory.** The run prints the peak heap at the end (sum of `MemoryPoolMXBean` heap peaks). Process RSS is measured only by the benchmark script (`/usr/bin/time`).

## Input rules

- **Header.** Required. Columns are matched by name after trimming, so order doesn't matter and extra columns are ignored. A missing or duplicated required column is fatal.
- **Line endings.** LF or CRLF. The last line may lack a newline. Blank lines are skipped silently.
- **Whitespace.** Spaces and tabs at both ends of every field are trimmed, so ` CMP001 ` and `CMP001` are the same campaign and ` 12 ` is a valid count. Spaces inside a value are kept in `campaign_id` (`CMP 001`) and make a number invalid (`1 2`).
- **Malformed rows.** Rows are skipped and counted by reason. The first 5 in the file are printed to stderr with their byte offset in the file and their text (at most 120 characters). There is no strict mode.
  - Byte offsets, not line numbers: a worker starts in the middle of the file and doesn't know how many lines come before its range. `tail -c +<offset+1> ad_data.csv | head -1` shows the row.

  | Reason | Rule |
  |---|---|
  | `WRONG_FIELD_COUNT` | number of fields ≠ number of header columns |
  | `QUOTED_FIELD` | the line contains `"` (RFC-4180 quoting is not supported) |
  | `EMPTY_CAMPAIGN_ID` | empty `campaign_id` after trimming |
  | `INVALID_DATE` | not `YYYY-MM-DD` with month 01–12 and day 01–31 (no calendar check; the date isn't used in aggregation) |
  | `INVALID_INTEGER` | impressions/clicks/conversions not plain digits after trimming (no sign, inner spaces, decimals or exponent) |
  | `INVALID_SPEND` | spend not `digits` or `digits.digits`; more than 6 decimals, an exponent (`1e3`), a sign or `.5` are all rejected |
  | `NUMBER_OVERFLOW` | a value that doesn't fit in a `long`; for spend, the value in micros (max `9223372036854.775807`) |
  | `LINE_TOO_LONG` | a line that doesn't fit in 1 MiB, terminator included |

- **Inconsistent but well-formed rows** (clicks > impressions, conversions > clicks) are aggregated and counted in the summary.
- **No data rows** (header only). Header-only result files are written, with a warning, and the exit code is 0.
- **Every data row malformed.** Exit code 1, because no result is better than a wrong one.

## Output rules

- Header `campaign_id,total_impressions,total_clicks,total_spend,total_conversions,CTR,CPA`.
- CTR 4 decimals; spend and CPA 2 decimals; `HALF_UP`.
- CTR = clicks / impressions, null when impressions = 0. CPA = spend / conversions, null when conversions = 0.
- A null metric is an empty cell, and that campaign is left out of that ranking.
- Ranking uses exact values with a `campaign_id` ascending tie-break. Fewer than 10 eligible campaigns means fewer rows.
- The `--output` directory is created if missing. Existing result files are replaced.
- Lines end with LF. `.gitattributes` keeps the test fixtures byte-exact on every OS.

## Run summary (stdout)

Threads, data rows, valid rows, skipped rows (total and per reason), inconsistent rows (only when there are any), campaigns, output files, processing time (from after argument parsing to the end of writing), and peak heap.

## Exit codes

| Code | Meaning |
|---|---|
| 0 | Success (also `--help`) |
| 1 | Processing error: empty file, invalid header, I/O failure, all rows malformed, a total too large for 64 bits |
| 2 | Invalid arguments (including `--threads` outside 1–64), or the input file is not found / not a readable regular file |

## Testing

- Unit tests for every parser rule.
- A golden end-to-end test, compared byte for byte. The expected files are generated by `scripts/make_e2e_expected.py`, a separate Python implementation of the same rules using exact integer arithmetic. It is only used to create these test files.
- Ranking and formatting tests: ties, null CTR/CPA, fewer than 10 campaigns, CTRs equal at 4 decimals, cross products that overflow `long`, `HALF_UP`, and the `vi_VN` locale.
- A differential test on 60 random files from a seeded generator. The files vary header order, extra columns, BOM, line endings, padding, blank lines and every kind of malformed row except `LINE_TOO_LONG`. Each file is checked against a slow reference implementation (`BufferedReader` + `String.split` + `BigInteger`/`BigDecimal`, with its own ranking and formatting) on totals, valid/skipped/inconsistent row counts, and both result files. The seed also picks the thread count (1–8) and the buffer size (1–128 bytes).
- Buffer-edge tests with every buffer size from 1 to 64 bytes.
- Thread tests: 1–8 threads × buffer sizes 1–1024 give identical totals, counts and samples. Plus edge cases: more threads than lines, a tiny file, a header-only file, a split point exactly after or on a newline, empty ranges, and worker or merge overflow.
- A benchmark script reporting median wall time per thread count, the peak heap and the process RSS, both with the default heap and with `-Xmx64m`.
