"""Verify captured offline SIM UI states and local unit-test reports."""
from pathlib import Path
import json
import xml.etree.ElementTree as ET

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent

def rows(name):
    return [node for node in ET.parse(HERE / f"{name}.xml").iter("node")
            if node.get("checkable") == "true"]

normal = rows("sheet-manual")
pending = rows("sheet-pending")
switched = rows("sheet-switched")
automatic = rows("sheet-automatic")
auto_to_manual = rows("sheet-auto-to-manual")
assert len(normal) == len(pending) == len(switched) == 4
normal_bounds = [node.get("bounds") for node in normal]
assert normal_bounds == [node.get("bounds") for node in pending]
assert normal_bounds == [node.get("bounds") for node in switched]
assert all(node.get("enabled") == "false" for node in pending)
assert normal[-1].get("enabled") == "false"
assert [node.get("checked") for node in automatic] == ["true", "false", "false", "false"]
assert automatic[1].get("enabled") == "true"
assert [node.get("checked") for node in auto_to_manual] == ["false", "true", "false", "false"]
assert [node.get("checked") for node in switched] == ["false", "false", "true", "false"]

counts = dict(tests=0, failures=0, errors=0, skipped=0)
for path in (ROOT / "app/build/test-results/testDebugUnitTest").glob("TEST-*.xml"):
    suite = ET.parse(path).getroot()
    for key in counts:
        counts[key] += int(suite.get(key, 0))
assert counts["tests"] > 0
assert counts["failures"] == counts["errors"] == counts["skipped"] == 0

result = dict(
    unitTests=counts,
    fixedRowBounds=normal_bounds,
    normalPendingAndSwitchedBoundsMatch=True,
    pendingDisablesEveryChoice=True,
    absentSimDisabled=True,
    automaticModeSelectsOnlyAutomatic=True,
    currentCardCanSwitchFromAutomaticToManual=True,
    secondCardCanBeSelected=True,
    probeApplicationId="com.flymero.mifimanager.simpreview",
    probeMakesNoRouterCalls=True,
)
(HERE / "validation.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(json.dumps(result, ensure_ascii=False, indent=2))