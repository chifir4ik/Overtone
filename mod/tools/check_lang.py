"""Verify bundled translations."""
from pathlib import Path
import json
import re

MOD = Path(__file__).resolve().parents[1]
LANG = MOD / "src/common/resources/assets/musicplayer/lang"
FIELD = re.compile(r"%(?:\d+\$)?[sd]|%%")


def unique(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f"Duplicate key {key}")
        result[key] = value
    return result


def load(locale):
    return json.loads((LANG / f"{locale}.json").read_text("utf8"), object_pairs_hook=unique)


def main():
    english = load("en_us")
    for path in sorted(LANG.glob("*.json")):
        data = load(path.stem)
        if data.keys() != english.keys():
            raise ValueError(f"{path.name}: mismatched keys {data.keys() ^ english.keys()}")
        for key, text in data.items():
            if not text.strip() or "�" in text or "▁" in text:
                raise ValueError(f"{path.name}: bad text in {key}")
            if sorted(FIELD.findall(text)) != sorted(FIELD.findall(english[key])) or "%" in FIELD.sub("", text):
                raise ValueError(f"{path.name}: bad placeholders in {key}")
        print(f"{path.stem}: {len(data)}")


if __name__ == "__main__":
    main()
