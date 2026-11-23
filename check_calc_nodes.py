import xml.etree.ElementTree as ET

tree = ET.parse("new-skripsi/04_experiments/orbiter/calc_dump.xml")
for n in tree.iter("node"):
    txt = n.attrib.get("text", "")
    desc = n.attrib.get("content-desc", "")
    rid = n.attrib.get("resource-id", "")
    cls = n.attrib.get("class", "")
    clickable = n.attrib.get("clickable", "")
    if txt or desc or "Button" in cls or clickable == "true":
        print(f"id={rid} txt={txt!r} desc={desc!r} cls={cls}")

