import urllib.request
import json
import time

def extract_first_json(text):
    text = text.strip()
    if not text.startswith("{"):
        text = "{" + text
    depth = 0
    in_quotes = False
    escape = False
    start = text.find("{")
    for i in range(start, len(text)):
        c = text[i]
        if escape:
            escape = False
            continue
        if c == "\\":
            escape = True
            continue
        if c == '"':
            in_quotes = not in_quotes
            continue
        if not in_quotes:
            if c == "{":
                depth += 1
            elif c == "}":
                depth -= 1
                if depth == 0:
                    return text[start:i+1]
    return text

raw_str = '{ "thought": "Input number 12", "action": "input", "target": "btn_1", "text": "1", "direction": "down" }</think>{"thought": "Enter 12 as the first digit", "action": "input", "target": "btn_1", "text": "1", "direction": "down"}'
clean = extract_first_json(raw_str)
print("Clean JSON:", clean)
parsed = json.loads(clean)
print("Parsed action:", parsed.get("action"), "target:", parsed.get("target"), "text:", parsed.get("text"))

