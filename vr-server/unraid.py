"""Generate a stash-s6 Unraid user template from an existing, trusted template."""
import argparse
from ipaddress import IPv4Address
import re
import sys
import xml.etree.ElementTree as ET


def integrate(xml, host, tv, directory):
    host, tv = IPv4Address(host), IPv4Address(tv)
    if not re.fullmatch(r"/mnt/(?:[A-Za-z0-9_.-]+/)+[A-Za-z0-9_.-]+", directory) or ".." in directory:
        raise ValueError("Use an absolute appdata directory under /mnt without spaces")
    root = ET.fromstring(xml)
    if root.findtext("Network") != "bridge" or root.findtext("Repository") != "ghcr.io/feederbox826/stash-s6:hwaccel":
        raise ValueError("Expected the bridge-networked stash-s6 hwaccel image")
    if any((root.findtext(name) or "").strip() for name in ("ExtraParams", "PostArgs")):
        raise ValueError("Existing ExtraParams or PostArgs must be merged manually")
    if any(c.get("Target") in ("VR_TV_IP", "19998", "/opt/stash-vr", "/run/stash-vr") for c in root.findall("Config")):
        raise ValueError("Conflicting VR configuration")
    for name in ("ExtraParams", "PostArgs"):
        if root.find(name) is None:
            ET.SubElement(root, name)
    root.find("ExtraParams").text = (
        f"--init --publish={host}:19998:19998/tcp "
        f"--mount=type=bind,src={directory},dst=/opt/stash-vr,readonly "
        "--mount=type=volume,source=stash-vr-eye-ram,target=/run/stash-vr,volume-nocopy "
        "--health-cmd='/usr/local/bin/python3 -I -B /opt/stash-vr/supervise.py --health'"
    )
    root.find("PostArgs").text = "/usr/local/bin/python3 -I -B /opt/stash-vr/supervise.py"
    ET.SubElement(root, "Config", Name="VR Fire TV IP", Target="VR_TV_IP", Default="",
                  Mode="", Description="Paired Fire TV IPv4 address for VR Flat Mode",
                  Type="Variable", Display="always", Required="true", Mask="false").text = str(tv)
    return ET.tostring(root, encoding="utf-8", xml_declaration=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("host")
    parser.add_argument("tv")
    parser.add_argument("directory")
    args = parser.parse_args()
    sys.stdout.buffer.write(integrate(sys.stdin.buffer.read(), args.host, args.tv, args.directory))
