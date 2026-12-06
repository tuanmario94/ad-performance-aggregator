#!/usr/bin/env python3
"""Generates the expected result files of the end-to-end test.

Only used to create src/test/resources/e2e/expected/top10_ctr.csv and top10_cpa.csv from
src/test/resources/e2e/input.csv. It is a separate implementation of the input and output rules in DESIGN.md, using
plain Python integers and fractions, so the expected files don't come from the Java code they test. It is not part of
the application and is not needed to build or run it. It skips the 1 MiB line-length rule, which the fixture
doesn't use. Needs Python 3.9 or later.

Usage: python3 scripts/make_e2e_expected.py
"""

import re
from fractions import Fraction
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
E2E = ROOT / "src" / "test" / "resources" / "e2e"
COLUMNS = ["campaign_id", "date", "impressions", "clicks", "spend", "conversions"]
REPORT_HEADER = "campaign_id,total_impressions,total_clicks,total_spend,total_conversions,CTR,CPA"
MAX_LONG = 2**63 - 1
MICROS = 10**6
TOP_N = 10
DIGITS = re.compile(r"[0-9]+")
SPEND = re.compile(r"[0-9]+(\.[0-9]{1,6})?")
DATE = re.compile(r"([0-9]{4})-([0-9]{2})-([0-9]{2})")


def parse_row(line, positions, column_count):
    """Returns (campaign_id, impressions, clicks, spend_micros, conversions), or None for a malformed row."""
    if '"' in line:
        return None
    fields = line.split(",")
    if len(fields) != column_count:
        return None
    value = {name: fields[positions[name]].strip(" \t") for name in COLUMNS}
    if not value["campaign_id"]:
        return None
    date = DATE.fullmatch(value["date"])
    if not date or not 1 <= int(date.group(2)) <= 12 or not 1 <= int(date.group(3)) <= 31:
        return None
    counts = []
    for name in ("impressions", "clicks", "conversions"):
        if not DIGITS.fullmatch(value[name]) or int(value[name]) > MAX_LONG:
            return None
        counts.append(int(value[name]))
    if not SPEND.fullmatch(value["spend"]):
        return None
    whole, _, fraction = value["spend"].partition(".")
    spend_micros = int(whole) * MICROS + int(fraction.ljust(6, "0") or "0")
    if spend_micros > MAX_LONG:
        return None
    return value["campaign_id"], counts[0], counts[1], spend_micros, counts[2]


def aggregate(text):
    lines = text.split("\n")
    header = [name.strip() for name in lines[0].removesuffix("\r").split(",")]
    positions = {name: header.index(name) for name in COLUMNS}
    totals = {}
    for line in lines[1:]:
        line = line.removesuffix("\r")
        if not line:
            continue
        row = parse_row(line, positions, len(header))
        if row is None:
            continue
        total = totals.setdefault(row[0], [0, 0, 0, 0])
        for i in range(4):
            total[i] += row[i + 1]
    return totals


def round_half_up(numerator, denominator, scale):
    """Formats numerator / denominator with `scale` decimals, rounding half up, using exact integer arithmetic."""
    quotient, remainder = divmod(numerator * 10**scale, denominator)
    if 2 * remainder >= denominator:
        quotient += 1
    return f"{quotient // 10**scale}.{quotient % 10**scale:0{scale}d}"


def format_row(campaign_id, total):
    impressions, clicks, spend_micros, conversions = total
    ctr = round_half_up(clicks, impressions, 4) if impressions else ""
    cpa = round_half_up(spend_micros, conversions * MICROS, 2) if conversions else ""
    spend = round_half_up(spend_micros, MICROS, 2)
    return f"{campaign_id},{impressions},{clicks},{spend},{conversions},{ctr},{cpa}"


def report(totals, eligible, sort_key):
    eligible_ids = [cid for cid, total in totals.items() if eligible(total)]
    rows = sorted(eligible_ids, key=lambda cid: (sort_key(totals[cid]), cid))
    return "".join(line + "\n" for line in [REPORT_HEADER] + [format_row(cid, totals[cid]) for cid in rows[:TOP_N]])


def main():
    text = (E2E / "input.csv").read_bytes().decode("utf-8-sig")
    totals = aggregate(text)
    expected = E2E / "expected"
    expected.mkdir(exist_ok=True)
    ctr_report = report(totals, lambda t: t[0] > 0, lambda t: -Fraction(t[1], t[0]))
    cpa_report = report(totals, lambda t: t[3] > 0, lambda t: Fraction(t[2], t[3]))
    (expected / "top10_ctr.csv").write_text(ctr_report, encoding="utf-8", newline="\n")
    (expected / "top10_cpa.csv").write_text(cpa_report, encoding="utf-8", newline="\n")
    print(f"Wrote {expected / 'top10_ctr.csv'} and {expected / 'top10_cpa.csv'} ({len(totals)} campaigns)")


if __name__ == "__main__":
    main()
