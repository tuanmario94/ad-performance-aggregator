#### prompt1: ####
I’m currently working on a recruitment coding challenge called Ad Performance Aggregator.
The requirements are clearly described in the README.md file, which I’ve placed in the same folder for your reference.
I’m planning to implement the solution using Java 21. 

Requirement:
1. Read,handle file CSV large datasets efficiently.
2. Aggregate data by campaign_id
For each campaign_id, compute:
- total_impressions
- total_clicks
- total_spend
- total_conversions
- CTR = total_clicks / total_impressions
- CPA = total_spend / total_conversions (If conversions = 0, ignore or return null for CPA)
3. Generate and export results to two CSV files:
- Top 10 campaigns with the highest CTR. 
File name: top10_ctr.csv
- Top 10 campaigns with the lowest CPA, excluding campaigns with zero conversions.
File name: top10_cpa.csv
4. Provide a CLI interface.
5. Handle malformed input, missing files, and edge cases.
6. Include automated tests.
7. Measure processing time and peak memory usage.

Task:
Before writing any code, analyze the requirements and propose an implementation approach.
Focus on:
1. System architecture and component responsibilities.
2. Memory-efficient CSV processing strategy.
3. Aggregation and Top 10 ranking algorithms.
4. Performance and memory optimization.
5. Error handling and edge cases.
6. Testing and benchmarking strategies.
7. Recommended libraries and project structure.
Identify ambiguous requirements and propose reasonable assumptions.
Explain important technical decisions and their trade-offs.

Constraints:
1. Do not load the entire CSV file into memory.
2. Avoid unnecessary frameworks and dependencies.
3. Prefer the simplest solution that meets all requirements.
4. Do not write implementation code yet.

Expected Output:
Provide a structured technical analysis and a proposed architecture suitable for a Senior Software Engineer assessment.



#### prompt2: ####
Thanks, the analysis is good. I read it again with the README and want to change a few things before coding.

I agree with most of your design: read the file by chunks with FileChannel, parse bytes directly, run in parallel with --threads (default = number of CPU cores, --threads 1 = run sequentially), sum with long and store spend as micros, rank with exact comparison (BigInteger), if tie then sort by campaign_id. Assumptions A1-A16 are ok for me.

Things I want to change:
1. Don't write a custom hash table, just use HashMap<String, CampaignAccumulator>. We only have 50 campaigns and I prefer simple code. If the benchmark shows it is slow, we can change it later.
2. Remove --strict. CLI only needs --input, --output, --threads, --help.
3. spend with more than 6 decimals or like 1e3 -> treat as malformed row.
4. Peak memory: print peak heap at the end of the run. RSS only measure in the bench script.

Notes:
- Project folder is ad-performance-aggregator, data file is ../ad_data.csv. Don't copy the csv into the project and add it to .gitignore.
- Java 21 + Maven, no library except JUnit 5 for test.
- Exit code: 0 = ok, 1 = error when processing, 2 = wrong args or file not found.
- Don't touch PROMPTS.md, I will update it myself.

Task (this step only):
1. Write DESIGN.md for the final design, short is ok.
2. Create the Maven project, CLI + exit codes, header parsing and RecordParser.
3. Write tests for the parser first: LF/CRLF, last line without newline, each type of bad row, number overflow, 45 / 45.5 / 45.50, BOM, missing column.
4. Run mvn test, all tests must pass.

Constraints:
- Stop after this step, don't do aggregation yet.
- No dead code, no commented code, no TODO.
- When done, tell me which files you created, what is different from DESIGN.md, and any questions.

#### prompt3: ####
I unzipped the project into exam/ and ran mvn test on my Mac with Java 21: [Tests run: 152, Failures: 0, Errors: 0, Skipped: 0].

Answers to your questions:
1. vn.tuantt.adagg is ok.
2. Keep exact header names. The error message already shows the missing columns, that's enough.
3. Parser rules: rejecting .5 and 45. is ok, leading zeros ok, date only check format is ok (we don't use date). But please trim spaces at both ends for all fields, including campaign_id. I don't want " CMP001" to become a different campaign without any warning. Update the tests and DESIGN.md for this.

Next step: make it work end to end with 1 thread.
- Implement the worker that reads the file with a buffer (lines can cross the buffer edge), sum per campaign, Ranker for top 10 CTR / CPA, and write the 2 CSV files. Buffer size should be a constructor param so tests can use very small buffers, not a CLI option.
- Replace the "Header OK" output in main with the real run summary (rows, skipped rows by reason, time, peak heap).
- Add the "all rows malformed -> exit 1" rule.
- Tests: ranking (tie, null CPA excluded, less than 10 campaigns, CTR equal at 4 decimals but different exactly), number format (HALF_UP, run with Locale vi_VN), lines crossing the buffer edge with buffer size 1..64, one end-to-end test comparing the output files byte by byte, and exit codes.

Then run it on ../ad_data.csv with --threads 1 and compare totals of all 50 campaigns with awk. If you can't access the file from your side, give me the commands and I will run them on my Mac and send you the output.

Same rules as before: stop after this step, don't do multi-thread yet, no dead code. When done, tell me what changed, what is different from DESIGN.md, and any questions.




#### prompt4: ####
I ran mvn -q package on my Mac (Java 21), tests passed. Then a full run with --threads 1 on my Mac: 2.91 s, peak heap 153.8 MiB, 0 skipped rows.
Answers:
1. Keep counting the inconsistent rows, but only print that line in the summary when the count > 0.
2. Byte offset is fine, no need for line numbers. Just write it in DESIGN.md.
3. Yes, run with -Xmx64m in the benchmark. Report both the default heap run and the -Xmx64m run.

Next step: multi-thread.
- Split the file into N byte ranges, move each split point to after the next newline. Each worker has its own HashMap, merge all at the end. Default threads = number of CPU cores, --threads 1 still works like now.
- If one worker fails, stop the others, exit 1 and don't write any output file.
- In test, add a simple reference implementation (BufferedReader + split + BigDecimal, slow but easy to trust) and a random CSV generator with a fixed seed, also with some bad rows.

Tests:
- Same result for threads 1 to 8 and small buffer sizes.
- Random files: result from the real code must be exactly the same as the reference, including skipped row counts.
- Edge cases: more threads than lines, very small file, split point falling exactly on a newline, empty chunk.

Then run ../ad_data.csv with --threads 1, 2, 4, 8, check that the output files are byte-identical for all of them, and tell me the time for each.

Same rules: stop after this step, no benchmark script or README yet, no dead code. When done, tell me what changed, what is different from DESIGN.md, and any questions.

#### prompt5: ####
mvn -q package passed on my Mac. Results on my Mac (full ad_data.csv):

| threads | processing time | peak heap |
|---|---|---|
| 1 | 2.96 s | 153.7 MiB |
| 2 | 1.54 s | 155.8 MiB |
| 4 | 0.84 s | 160.0 MiB |
| 8 | 0.67 s | 201.7 MiB |
| default (10) | 0.61 s | 205.7 MiB |
| default (10), -Xmx64m | 0.64 s | 59.1 MiB |

Output files are identical for 2, 4, 8 threads vs 1 thread.
Machine: Apple M4, 10 cores, 16 GB RAM, macOS, Java 21.

Answers:
1. Limit --threads to 1..64. Outside that range is a usage error, exit 2. I don't want a limit based on cores because the same command would work on one machine and fail on another.
2. Yes, report both. Processing time from the program and wall-clock time from the bench script, and say clearly which is which in the README.

One thing to check: interrupting a thread that is reading a FileChannel closes the channel. If workers share one channel, the other workers will fail with a "channel closed" error. Please make sure the error message shows the real root cause, not this secondary error, and add a test for it.

Next step, the last one:
- scripts/bench.sh: 1 warm-up + 5 runs for --threads 1, 2, 4, 8 and default. Show median and min wall-clock time, processing time, peak heap and RSS (/usr/bin/time -l on macOS, -v on Linux). Also a run with -Xmx64m. Save the log to benchmarks/.
- Dockerfile: multi-stage (maven:3.9-eclipse-temurin-21 -> eclipse-temurin:21-jre), mount the data as a volume.
- README.md: setup, how to run (local and Docker), how to run tests, libraries used, processing time and peak memory, assumptions and main decisions (short, link to DESIGN.md). Use the numbers from my Mac above for now. I will run bench.sh on my Mac later and send you the log to update.
- Final review of the whole code: dead code, unused classes or options, naming, anything too complicated for a reviewer to read. If some classes can be merged or removed, tell me first, don't change them yet.

Don't touch PROMPTS.md. When done, tell me what changed and any questions.


#### prompt6: ####
I ran bash scripts/bench.sh on my Mac, the log is benchmarks/bench-20261206-170307.log. Results are stable and the output files are identical across all configurations.
Docker: build and run OK on my Mac (Docker Desktop) with the commands in the README. Tests ran during the build. The run wrote the output to results/. Processing time in Docker is 0.83 s, peak heap 162.0 MiB, a bit slower than native because of the Docker Desktop VM file sharing. Please mention this in the README and check that results/ is still the same as the committed version.

Answers:
1. Apply all 4 proposals. For the Python script, say in the README that it is only used to generate the expected test files.
2. Yes, keep the log in benchmarks/ and update the README table from it. Use the wall-clock and processing time from the log, and keep the -Xmx64m result because it shows the memory is bounded (59.2 MiB heap, 115.7 MiB RSS for a 1 GB file).

After that:
- Run all tests and one full run on ../ad_data.csv, check the output is still the same as results/.
- Check the README once more against the challenge README: setup, how to run, libraries used, processing time for the 1GB file, peak memory, Dockerfile, benchmark logs, PROMPTS.md.
- Check .gitignore: ad_data.csv and the zip must not be committed, results/ and benchmarks/ must be committed.

Don't touch PROMPTS.md. When done, tell me what changed and if anything is still missing before I push to GitHub.