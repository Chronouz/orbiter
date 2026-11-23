import urllib.request
import json
import time

payload = {
    "temperature": 0.1,
    "max_tokens": 150,
    "stream": False,
    "messages": [
        {
            "role": "system",
            "content": "You are Orbiter, an autonomous on-device Android GUI agent. Return ONLY a JSON object: {\"action\": \"open_app\"|\"click\"|\"input\"|\"scroll\"|\"back\"|\"home\"|\"done\", \"target\": \"target element text or id or app name\", \"text\": \"text to type if input\", \"direction\": \"up\"|\"down\"|\"left\"|\"right\", \"thought\": \"short reason\"}"
        },
        {
            "role": "user",
            "content": """User Goal: Buka kalkulator dan input angka 12
Current App: Calculator (com.transsion.calculator)
Previous Actions:
Turn 1: Action=open_app, Result=Berhasil membuka aplikasi com.transsion.calculator

Current Screen Elements:
[
  {"id": "formula", "desc": "Tidak ada formula", "editable": true},
  {"id": "digit_1", "txt": "1"},
  {"id": "digit_2", "txt": "2"},
  {"id": "digit_3", "txt": "3"},
  {"id": "op_add", "desc": "tambah"}
]"""
        },
        {
            "role": "assistant",
            "content": "{"
        }
    ]
}

t0 = time.time()
req = urllib.request.Request(
    "http://127.0.0.1:8080/v1/chat/completions",
    data=json.dumps(payload).encode("utf-8"),
    headers={"Content-Type": "application/json"}
)

with urllib.request.urlopen(req) as resp:
    res = json.loads(resp.read().decode("utf-8"))
    t1 = time.time()
    print("Elapsed:", round(t1 - t0, 2), "s")
    print(res["choices"][0]["message"]["content"])

