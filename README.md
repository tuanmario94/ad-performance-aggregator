# Ad Performance Aggregator

A command-line tool that reads a large CSV of advertising records (about 1 GB, 26.8 million rows), aggregates them
by `campaign_id`, and writes two reports:

- `top10_ctr.csv`: the 10 campaigns with the highest CTR (clicks / impressions)
- `top10_cpa.csv`: the 10 campaigns with the lowest CPA (spend / conversions), leaving out campaigns with no conversions

The results for the provided `ad_data.csv` are in [`results/`](results/).

Java 21, no runtime dependencies. The file is streamed in parallel byte ranges and parsed straight from bytes, so
memory doesn't grow with the file size.

## Results on the 1 GB file

From [`benchmarks/bench-20261206-170307.log`](benchmarks/bench-20261206-170307.log): Apple M4 (10 cores, 16 GB RAM),
macOS, Java 21, the full 1,043,304,870-byte `ad_data.csv`, 1 warm-up and 5 measured runs per configuration. Times
are medians.

| Configuration | Wall-clock time | Processing time | Peak heap | Peak RSS |
|---|---|---|---|---|
| `--threads 1` | 3.04 s | 3.00 s | 153.9 MiB | 209.4 MiB |
| `--threads 2` | 1.62 s | 1.57 s | 155.9 MiB | 211.8 MiB |
| `--threads 4` | 0.89 s | 0.85 s | 159.9 MiB | 216.9 MiB |
| `--threads 8` | 0.73 s | 0.69 s | 201.7 MiB | 276.7 MiB |
| default (10 threads) | **0.69 s** | **0.64 s** | 205.7 MiB | 281.3 MiB |
| default, `-Xmx64m` | 0.72 s | 0.69 s | **59.2 MiB** | **115.7 MiB** |

- **Wall-clock time** is measured from outside the program by `scripts/bench.sh` with `/usr/bin/time`. It includes
  JVM startup (about 0.05 s here).
- **Processing time** is printed by the program itself. It runs from after argument parsing to the end of writing the
  result files, so it excludes JVM startup.
- **Peak heap** is printed by the program: the sum of the peak usage of the JVM heap pools. **Peak RSS** is the process
  maximum resident set size from `/usr/bin/time`.
- **Memory is bounded.** With the default heap size the JVM collects garbage late, so peak heap mostly shows when the
  collector ran. With `-Xmx64m` the whole 1 GB file is processed with 59.2 MiB of heap and 115.7 MiB RSS, at almost
  the same speed.
- The result files are byte-identical for every configuration (checked by the benchmark script).
- In Docker (Docker Desktop on the same Mac, default settings) the processing time was 0.83 s with 162.0 MiB peak heap.
  That's slower than native because Docker Desktop reads the mounted input file through its VM's file sharing.

## Requirements

- Java 21
- Maven 3.9 (to build and run the tests)
- Docker (optional)

## Build and test

```bash
mvn package
```

This compiles the code, runs all tests and creates `target/ad-performance-aggregator.jar`. To run only the tests:
`mvn test`.

## Run

The dataset is not in this repository. Download `ad_data.csv.zip` from the challenge repository and unzip it, for
example next to this project:

```bash
unzip ad_data.csv.zip -d ..
java -jar target/ad-performance-aggregator.jar --input ../ad_data.csv --output results/
```

| Option | Meaning |
|---|---|
| `--input <file>` | CSV file to process (required) |
| `--output <dir>` | Directory for `top10_ctr.csv` and `top10_cpa.csv`, created if missing (required) |
| `--threads <n>` | Number of worker threads, 1 to 64 (default: number of CPU cores, at most 64) |
| `-h`, `--help` | Show the help and exit |

| Exit code | Meaning |
|---|---|
| 0 | Success |
| 1 | Processing error: empty file, invalid header, I/O error, all rows malformed, or a campaign total too large for 64 bits |
| 2 | Invalid arguments, or the input file is missing or not readable |

At the end of a run the program prints a summary:

```
Input:              ../ad_data.csv
Threads:            10
Data rows:          26,843,544
Valid rows:         26,843,544
Skipped rows:       0
Campaigns:          50
Output:             results/top10_ctr.csv, results/top10_cpa.csv
Processing time:    0.64 s
Peak heap:          205.7 MiB
```

Malformed rows are skipped, counted by reason in the summary, and the first 5 are printed to stderr with their byte
offset in the file.

## Run with Docker

The image builds the jar (and runs the tests) in a Maven stage, then runs it on a JRE-only image. The input file and the
output directory are mounted as volumes:

```bash
docker build -t ad-performance-aggregator .
mkdir -p results
docker run --rm --user "$(id -u):$(id -g)" \
  -v "$(pwd)/../ad_data.csv:/data/ad_data.csv:ro" \
  -v "$(pwd)/results:/output" \
  ad-performance-aggregator
```

By default the container runs `--input /data/ad_data.csv --output /output`. Arguments after the image name replace
these defaults, for example `... ad-performance-aggregator --input /data/ad_data.csv --output /output --threads 4`.
On macOS, Docker Desktop reads bind-mounted files through its VM, which is slower than the host: on the Mac above the
run took 0.83 s of processing time instead of 0.64 s natively.

## Benchmark

```bash
mvn package
scripts/bench.sh ../ad_data.csv
```

For `--threads 1, 2, 4, 8`, the default, and the default with `-Xmx64m`, the script does 1 warm-up run and 5 measured
runs. It reports:

- median and minimum wall-clock time, measured by `/usr/bin/time`;
- median and minimum processing time, printed by the program;
- the maximum peak heap and peak RSS.

It also checks that all configurations write byte-identical files, and saves the log in `benchmarks/`. It runs on
macOS (`/usr/bin/time -l`) and Linux (`/usr/bin/time -v`). The log used for the table above is
[`benchmarks/bench-20261206-170307.log`](benchmarks/bench-20261206-170307.log).

## Libraries

- **Runtime:** none, only the Java 21 standard library. I didn't use a CSV library because the format is fixed and
  simple, and parsing bytes directly avoids creating a `String` for every field of 26.8 million rows.
- **Tests:** JUnit 5 (`junit-jupiter`, including parameterized tests).
- **Build:** Maven with the standard compiler, surefire and jar plugins.

## How it works

1. **Header.** Read the header line (UTF-8 BOM and CRLF allowed) and find the required columns by name, so their
   order doesn't matter and extra columns are ignored.
2. **Split.** Cut the data section into one byte range per thread. Move each cut to just after the next newline, so
   every line belongs to exactly one range.
3. **Aggregate in parallel.** Each worker reads its range through a `FileChannel` with one reusable 1 MiB buffer. It
   parses each line in place and sums it into its own `HashMap<String, accumulator>`. Spend is kept as a `long` in
   micro-dollars, so all sums are exact.
4. **Merge** the worker maps and row counters in file order.
5. **Rank and write.** CTR and CPA are compared exactly (cross-multiplied as `BigInteger`), with ties broken by
   `campaign_id`. Values are formatted with `BigDecimal`, `HALF_UP`: CTR to 4 decimals, spend and CPA to 2.

## Assumptions and main decisions

The details are in [`DESIGN.md`](DESIGN.md). In short:

- **Rows are summed as-is.** The same `(campaign_id, date)` appears about 3,000 times in the file, so rows are not
  deduplicated.
- **Empty metrics.** CPA is empty when a campaign has no conversions; those campaigns are left out of the CPA ranking.
  The same goes for CTR without impressions.
- **Exact ranking.** All top-10 CTRs in the real data show as `0.0275` at 4 decimals, so ranking on rounded values
  would give an arbitrary order. Ranking uses exact values, then `campaign_id`.
- **Malformed rows are skipped, not fatal.** The reasons are a wrong field count, quoted fields (not supported), an
  empty `campaign_id`, an invalid date, an invalid or overflowing number, spend with more than 6 decimals or an
  exponent, or a line longer than 1 MiB. If every row is malformed, the program exits with 1 and writes nothing.
- **Whitespace.** Spaces and tabs around every field are trimmed, so ` CMP001 ` is the same campaign as `CMP001`.
- **Inconsistent rows are kept.** Rows with clicks > impressions or conversions > clicks are well-formed, so they are
  aggregated and counted in the summary.
- **Safe failures.** If a worker fails, the others are stopped, the original error is reported, exit code 1, and no
  output file is written. Result files are written through a temporary file and an atomic move.
- **Locale.** Output never depends on the default locale; on a Vietnamese locale, `String.format` would print
  `0,0275`.

## Tests

`mvn test` runs about 500 tests:

- **Parser:** every rule, plus number edge cases and overflow.
- **Buffer edges:** lines crossing the buffer edge, for every buffer size from 1 to 64 bytes.
- **Splitting:** cut points right after or on a newline, empty ranges, more threads than lines.
- **Ranking and formatting:** ties, empty CPA, CTRs equal at 4 decimals, `HALF_UP`, the `vi_VN` locale.
- **Golden end-to-end test:** a hand-written input with the edge cases, compared byte for byte against expected files.
  The expected files were generated by `scripts/make_e2e_expected.py`, a separate Python implementation of the same
  rules. That script is only used to generate these test files; it is not needed to build, test or run the program.
- **Reference comparison:** 60 random files from a seeded generator, including malformed rows, are compared with a
  simple reference implementation (`BufferedReader` + `String.split` + `BigDecimal`) on totals, row counts and both
  result files, using 1 to 8 threads.
- **Exit codes and failures:** including that a worker failure reports the real cause, not the "channel closed"
  errors it causes in the other workers.

On the real file, the totals of all 50 campaigns were also checked against an independent `awk` script.

## AI assistance

I used an AI coding assistant (Claude) for this challenge. The prompts I used are in [`PROMPTS.md`](PROMPTS.md), step
by step: requirement analysis, design, parser, single-thread version, multi-threading, and benchmarks and review.

## Project structure

```
src/main/java/vn/tuantt/adagg/
  AdPerformanceAggregator.java  entry point, exit codes, run summary
  cli/                          argument parsing
  ingest/                       header and line parsing
  aggregate/                    file splitting, parallel workers, per-campaign totals
  report/                       ranking and CSV output
src/test/                       unit, end-to-end and reference-comparison tests
scripts/bench.sh                benchmark script
scripts/make_e2e_expected.py    generates the expected files of the end-to-end test (test data only)
benchmarks/                     benchmark logs
results/                        top10_ctr.csv and top10_cpa.csv for the provided ad_data.csv
DESIGN.md                       design decisions and input/output rules
PROMPTS.md                      prompts used with the AI assistant
```
