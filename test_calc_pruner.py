import xml.etree.ElementTree as ET
import json

tree = ET.parse("new-skripsi/04_experiments/orbiter/calc_dump.xml")
nodes = []
for n in tree.iter("node"):
    txt = n.attrib.get("text")
    desc = n.attrib.get("content-desc")
    rid = n.attrib.get("resource-id")
    is_edit = n.attrib.get("class") == "android.widget.EditText"
    clickable = n.attrib.get("clickable") == "true"
    
    if txt or desc or is_edit or clickable:
        sem_id = rid if rid else (txt if txt else desc)
        m = {"id": sem_id}
        if txt: m["txt"] = txt
        if desc: m["desc"] = desc
        nodes.append(m)

print("Nodes count:", len(nodes))
print(json.dumps(nodes[:20], indent=2))

