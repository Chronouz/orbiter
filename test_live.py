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
            "content": "You are Orbiter, an autonomous on-device Android GUI agent. Return ONLY a JSON object: {\"thought\": \"...\", \"action\": \"click\"|\"input\"|\"scroll\"|\"back\"|\"home\"|\"done\", \"target\": \"...\", \"text\": \"...\", \"direction\": \"...\"}"
        },
        {
            "role": "user",
            "content": "User Goal: Buka kalkulator dan input angka 12\nScreen Elements: [{\"text\":\"Calculator\",\"clickable\":true,\"id\":\"com.transsion.calculator\"}]"
        },
        {
            "role": "assistant",
            "content": "{\"thought\": \"Open calculator app\", \"action\": \"open_app\", \"target\": \"calculator\"}"
        },
        {
            "role": "user",
            "content": "Action open_app executed. Calculator is now open.\nCurrent Screen Elements:\n[{\"text\":\"1\",\"id\":\"btn_1\",\"clickable\":true},{\"text\":\"2\",\"id\":\"btn_2\",\"clickable\":true},{\"text\":\"+\",\"id\":\"btn_plus\",\"clickable\":true}]"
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
    print(json.dumps(res, indent=2))
