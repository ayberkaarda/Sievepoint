"""Draws docs/images/failures.svg from load/failures.csv. Needs nothing but Python.

Usage: python load/graph.py <second in which the engine was killed> <Kafka> <PostgreSQL>
"""

import csv
import math
import sys
from pathlib import Path

HERE = Path(__file__).parent
WIDTH, HEIGHT = 900, 400
LEFT, RIGHT, TOP, BOTTOM = 72, 24, 100, 52
LOW, HIGH = 10, 100_000
INK, MUTED, GRID, LINE, SOFT = "#25282a", "#5c6164", "#e0e3e1", "#4f6f5a", "#9db5a4"

with open(HERE / "failures.csv", encoding="utf-8") as file:
    rows = [(int(r["second"]), float(r["p50_ms"]), float(r["p99_ms"])) for r in csv.DictReader(file)]
last = rows[-1][0]


def x(second):
    return LEFT + (WIDTH - LEFT - RIGHT) * second / last


def y(millis):
    share = (math.log10(max(LOW, millis)) - math.log10(LOW)) / (math.log10(HIGH) - math.log10(LOW))
    return HEIGHT - BOTTOM - (HEIGHT - TOP - BOTTOM) * share


out = [
    f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {WIDTH} {HEIGHT}" role="img" '
    f'font-family="system-ui, sans-serif" font-size="14" fill="{MUTED}">',
    "<title>How long a payment waits for its decision while parts of the system are killed</title>",
    f'<rect width="{WIDTH}" height="{HEIGHT}" fill="#ffffff"/>',
    f'<text x="20" y="30" font-size="17" font-weight="600" fill="{INK}">'
    "How long a payment waits for its decision, 500 per second</text>",
]
for place, colour, name in [(20, LINE, "p99 of the second"), (200, SOFT, "p50 of the second")]:
    out.append(f'<path d="M{place} 53h18" stroke="{colour}" stroke-width="3" stroke-linecap="round"/>')
    out.append(f'<text x="{place + 26}" y="58">{name}</text>')
for millis, name in [(10, "10 ms"), (100, "100 ms"), (1_000, "1 s"), (10_000, "10 s"), (100_000, "100 s")]:
    out.append(f'<path d="M{LEFT} {y(millis):.1f}H{WIDTH - RIGHT}" stroke="{GRID}"/>')
    out.append(f'<text x="{LEFT - 10}" y="{y(millis) + 5:.1f}" text-anchor="end">{name}</text>')
for second in range(0, last + 1, 10):
    out.append(f'<text x="{x(second):.1f}" y="{HEIGHT - BOTTOM + 22}" text-anchor="middle">{second}</text>')
out.append(f'<text x="{WIDTH - RIGHT}" y="{HEIGHT - 8}" text-anchor="end">Second in which the payment was sent</text>')
for second, name in zip(map(int, sys.argv[1:]), ["one of two engines", "Kafka", "PostgreSQL"]):
    out.append(f'<path d="M{x(second):.1f} {TOP - 6}V{HEIGHT - BOTTOM}" stroke="{INK}" stroke-dasharray="3 4"/>')
    out.append(f'<text x="{x(second):.1f}" y="{TOP - 14}" text-anchor="middle" fill="{INK}">{name}</text>')
for place, colour in [(1, SOFT), (2, LINE)]:
    line = " ".join(f"{x(row[0]):.1f},{y(row[place]):.1f}" for row in rows)
    out.append(
        f'<polyline points="{line}" fill="none" stroke="{colour}" stroke-width="2" '
        'stroke-linejoin="round" stroke-linecap="round"/>'
    )
out.append("</svg>")
target = HERE.parent / "docs" / "images" / "failures.svg"
target.parent.mkdir(exist_ok=True)
target.write_text("\n".join(out) + "\n", encoding="utf-8", newline="\n")
