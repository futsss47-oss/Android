"""Generate a JVM fixture using the actual Kotlin finder, not a copied implementation."""
from pathlib import Path
import sys

app = Path(__file__).resolve().parents[1]
source = (app / "app/src/main/java/com/example/aiphoneassistant/PhoneAccessibilityService.kt").read_text()
start = source.index(" private fun findAndClick(")
end = source.index("\n private fun notifyUser", start)
fixture = Path(__file__).with_name("NamedControlRevalidation.fixture.kt.txt").read_text()
assert fixture.count(" // PRODUCTION_FINDER") == 1
Path(sys.argv[1]).write_text(fixture.replace(" // PRODUCTION_FINDER", source[start:end]))
