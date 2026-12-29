import unittest
from unittest.mock import patch, Mock
import xml.etree.ElementTree as ET

from unraid import integrate
import supervise

TEMPLATE = """<Container version="2">
<Name>stash-s6</Name><Network>bridge</Network>
<Repository>ghcr.io/feederbox826/stash-s6:hwaccel</Repository>
<ExtraParams/><PostArgs/>
<Config Type="Path" Target="/config">/mnt/user/appdata/stash</Config>
<Config Type="Variable" Target="STASH_PORT">9998</Config>
</Container>"""
OPTIONS = ("192.0.2.1", "192.0.2.10", "/mnt/user/appdata/vr")


class IntegrationTests(unittest.TestCase):
    def test_existing_settings_and_lan_binding(self):
        generated = integrate(TEMPLATE, *OPTIONS)
        root = ET.fromstring(generated)
        for node in ET.fromstring(TEMPLATE):
            if node.tag not in ("ExtraParams", "PostArgs"):
                self.assertEqual(root.find(node.tag if node.tag != "Config" else
                                           f"Config[@Target='{node.get('Target')}']").text, node.text)
        self.assertIn("--publish=192.0.2.1:19998:19998/tcp", root.findtext("ExtraParams"))
        self.assertIn("dst=/opt/stash-vr,readonly", root.findtext("ExtraParams"))
        self.assertIn("target=/run/stash-vr,volume-nocopy", root.findtext("ExtraParams"))
        self.assertIn("--health", root.findtext("ExtraParams"))
        self.assertEqual(root.findtext("Config[@Target='VR_TV_IP']"), OPTIONS[1])
        self.assertEqual(root.findtext("PostArgs"), "/usr/local/bin/python3 -I -B /opt/stash-vr/supervise.py")
        with self.assertRaises(ValueError):
            integrate(generated, *OPTIONS)

    def test_reject_conflicts(self):
        for xml in (TEMPLATE.replace("bridge", "host"), TEMPLATE.replace(":hwaccel", ":latest"),
                    TEMPLATE.replace("<PostArgs/>", "<PostArgs>another command</PostArgs>"),
                    TEMPLATE.replace("<ExtraParams/>", "<ExtraParams>--init</ExtraParams>")):
            with self.assertRaises(ValueError):
                integrate(xml, *OPTIONS)
        with self.assertRaises(ValueError):
            integrate(TEMPLATE, *OPTIONS[:2], "/mnt/user/test;echo")

    def test_worker_failure_does_not_stop_stash(self):
        stash = Mock(returncode=0)
        stash.poll.side_effect = [None, None, None, 0]
        dead = Mock()
        dead.poll.return_value = 1
        replacement = Mock()
        with patch.object(supervise.signal, "signal"), patch.object(supervise.time, "sleep"), \
                patch.object(supervise.time, "monotonic", side_effect=[0, 1, 2, 8]), \
                patch.object(supervise.subprocess, "Popen", return_value=stash) as start, \
                patch.object(supervise, "start_worker", side_effect=[dead, replacement]) as spawn, \
                patch.object(supervise, "terminate") as stop, patch("builtins.print"):
            self.assertEqual(supervise.main(), 0)
            start.assert_called_once_with(["/bin/bash", "/opt/entrypoint.sh"], start_new_session=True)
            self.assertEqual(spawn.call_count, 2)
            self.assertEqual([call.args[0] for call in stop.call_args_list], [dead, replacement, stash])
