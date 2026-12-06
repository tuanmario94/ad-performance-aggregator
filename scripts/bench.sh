#!/usr/bin/env bash
#
# Benchmarks the aggregator on the full input file.
#
# Each configuration gets 1 warm-up run and RUNS measured runs (default 5). For each configuration it reports:
#   - wall-clock time: measured outside the JVM by /usr/bin/time, so it includes JVM startup (median and min)
#   - processing time: printed by the program, from after argument parsing to the end of writing (median and min)
#   - peak heap: printed by the program (max over the runs)
#   - peak RSS: process maximum resident set size from /usr/bin/time (max over the runs)
# It also checks that every configuration writes byte-identical result files.
#
# Usage:   scripts/bench.sh [input-file]          (default input: ../ad_data.csv next to the project)
#          RUNS=3 scripts/bench.sh                (fewer measured runs)
# Output:  a table on stdout, also saved with the raw values to benchmarks/bench-<timestamp>.log

set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
INPUT="${1:-$ROOT/../ad_data.csv}"
JAR="$ROOT/target/ad-performance-aggregator.jar"
RUNS="${RUNS:-5}"
LOG_DIR="$ROOT/benchmarks"
LOG="$LOG_DIR/bench-$(date +%Y%m%d-%H%M%S).log"
HEADER_FORMAT="%-24s %10s %9s %11s %9s %11s %10s"
ROW_FORMAT="%-24s %10.2f %9.2f %11.2f %9.2f %11.1f %10.1f\n"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

if [ ! -f "$INPUT" ]; then
    echo "Input file not found: $INPUT" >&2
    exit 2
fi
if [ ! -x /usr/bin/time ]; then
    echo "/usr/bin/time is required (on Debian/Ubuntu: apt-get install time)" >&2
    exit 2
fi
if [ ! -f "$JAR" ]; then
    (cd "$ROOT" && mvn -q -B package -DskipTests)
fi

case "$(uname -s)" in
    Darwin)
        TIME_FLAG="-l"
        CPU="$(sysctl -n machdep.cpu.brand_string)"
        CORES="$(sysctl -n hw.ncpu)"
        MEMORY_GIB="$(( $(sysctl -n hw.memsize) / 1024 / 1024 / 1024 ))"
        ;;
    *)
        TIME_FLAG="-v"
        CPU="$(grep -m1 'model name' /proc/cpuinfo | cut -d: -f2 | sed 's/^ *//')"
        CORES="$(nproc)"
        MEMORY_GIB="$(( $(awk '/MemTotal/ {print $2}' /proc/meminfo) / 1024 / 1024 ))"
        ;;
esac

# Wall-clock seconds from /usr/bin/time output: "0.65 real ..." (macOS -l) or "Elapsed (wall clock) ...: 0:05.92" (-v).
wall_seconds() {
    if [ "$TIME_FLAG" = "-l" ]; then
        awk '/ real / {print $1; exit}' "$1"
    else
        awk -F': ' '/Elapsed \(wall clock\)/ {
            n = split($2, parts, ":"); seconds = 0
            for (i = 1; i <= n; i++) seconds = seconds * 60 + parts[i]
            print seconds; exit
        }' "$1"
    fi
}

# Peak RSS in MiB: macOS -l reports bytes, GNU time -v reports kilobytes.
rss_mib() {
    if [ "$TIME_FLAG" = "-l" ]; then
        awk '/maximum resident set size/ {printf "%.1f\n", $1 / 1048576; exit}' "$1"
    else
        awk -F': ' '/Maximum resident set size/ {printf "%.1f\n", $2 / 1024; exit}' "$1"
    fi
}

processing_seconds() { awk '/^Processing time:/ {print $3; exit}' "$1"; }
peak_heap_mib() { awk '/^Peak heap:/ {print $3; exit}' "$1"; }

median() {
    sort -n | awk '{v[NR] = $1} END {if (NR % 2) print v[(NR + 1) / 2]; else print (v[NR / 2] + v[NR / 2 + 1]) / 2}'
}
minimum() { sort -n | head -1; }
maximum() { sort -n | tail -1; }

log() { echo "$*" | tee -a "$LOG"; }

# run_config <id> <label> <jvm options> <program options>; the options are word-split on purpose.
run_config() {
    local id="$1" label="$2" jvm_options="$3" program_options="$4"
    local output="$WORK/out-$id" run
    for run in $(seq 0 "$RUNS"); do
        if ! /usr/bin/time "$TIME_FLAG" java $jvm_options -jar "$JAR" --input "$INPUT" --output "$output" \
                $program_options > "$WORK/stdout" 2> "$WORK/stderr"; then
            echo "Run failed for $label:" >&2
            cat "$WORK/stdout" "$WORK/stderr" >&2
            exit 1
        fi
        if [ "$run" -eq 0 ]; then
            continue
        fi
        wall_seconds "$WORK/stderr" >> "$WORK/$id.wall"
        processing_seconds "$WORK/stdout" >> "$WORK/$id.processing"
        peak_heap_mib "$WORK/stdout" >> "$WORK/$id.heap"
        rss_mib "$WORK/stderr" >> "$WORK/$id.rss"
    done

    printf "$ROW_FORMAT" "$label" \
        "$(median < "$WORK/$id.wall")" "$(minimum < "$WORK/$id.wall")" \
        "$(median < "$WORK/$id.processing")" "$(minimum < "$WORK/$id.processing")" \
        "$(maximum < "$WORK/$id.heap")" "$(maximum < "$WORK/$id.rss")" | tee -a "$LOG"
    {
        echo "  raw wall (s):       $(tr '\n' ' ' < "$WORK/$id.wall")"
        echo "  raw processing (s): $(tr '\n' ' ' < "$WORK/$id.processing")"
        echo "  raw peak heap (MiB): $(tr '\n' ' ' < "$WORK/$id.heap")"
        echo "  raw peak RSS (MiB):  $(tr '\n' ' ' < "$WORK/$id.rss")"
    } >> "$LOG"

    if [ -d "$WORK/out-t1" ] && [ "$id" != "t1" ]; then
        for file in top10_ctr.csv top10_cpa.csv; do
            if ! cmp -s "$WORK/out-t1/$file" "$output/$file"; then
                log "ERROR: $file of '$label' differs from --threads 1"
                exit 1
            fi
        done
    fi
}

mkdir -p "$LOG_DIR"
log "Ad Performance Aggregator benchmark - $(date '+%Y-%m-%d %H:%M:%S')"
log "Machine: $CPU, $CORES cores, $MEMORY_GIB GiB RAM, $(uname -sr)"
log "Java:    $(java -version 2>&1 | grep -v 'Picked up' | head -1)"
log "Input:   $INPUT ($(wc -c < "$INPUT" | tr -d ' ') bytes)"
log "Runs:    1 warm-up + $RUNS measured runs per configuration"
log ""
log "$(printf "$HEADER_FORMAT" "Configuration" "Wall med" "Wall min" "Proc med" "Proc min" "Heap max" "RSS max")"
log "$(printf "$HEADER_FORMAT" "" "(s)" "(s)" "(s)" "(s)" "(MiB)" "(MiB)")"

run_config t1 "--threads 1" "" "--threads 1"
run_config t2 "--threads 2" "" "--threads 2"
run_config t4 "--threads 4" "" "--threads 4"
run_config t8 "--threads 8" "" "--threads 8"
run_config default "default ($CORES cores)" "" ""
run_config default-xmx64m "default, -Xmx64m" "-Xmx64m" ""

log ""
log "Wall = /usr/bin/time, includes JVM startup. Proc = 'Processing time' printed by the program."
log "Result files are byte-identical across all configurations."
log "Log saved to $LOG"
