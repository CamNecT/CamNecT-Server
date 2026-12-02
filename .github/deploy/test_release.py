import contextlib
import io
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import release


class ReleaseTest(unittest.TestCase):
    def test_memory_limit_accounts_for_workers_and_measured_peak(self):
        mib = 1024 * 1024
        self.assertEqual(release.app_memory_limit(700 * mib, 2000 * mib, True, None), str(875 * mib))
        with self.assertRaises(ValueError):
            release.app_memory_limit(700 * mib, 2000 * mib, True, "600")
        with self.assertRaises(ValueError):
            release.app_memory_limit(1000 * mib, 2000 * mib, True, None)

    def test_memory_limit_for_first_transition_and_later_releases(self):
        mib = 1024 * 1024
        cases = [
            # container limit, saved limit, explicit limit, observed peak, expected limit (MiB)
            (0, 0, "875", 982, 875),
            (0, 0, "876", 982, None),
            (0, 0, "", 982, None),
            (0, 0, "", 600, 750),
            (875, 875, "", 700, 875),
            (875, 0, "850", 700, None),
            (0, 875, "850", 700, None),
            (0, 875, "875", 982, None),
            (800, 800, "850", 860, None),
            (800, 800, "850", 700, 850),
        ]
        for current, saved, manual, peak, expected in cases:
            with self.subTest(current=current, saved=saved, manual=manual, peak=peak):
                env = {"COMPOSE_PROFILES": "image-suggestions", "CAMNECT_APP_MEMORY_MIB": manual}
                previous = {"CAMNECT_APP_MEMORY_BYTES": str(saved * mib)} if saved else {}
                app = {"State": {"Running": True}, "HostConfig": {"Memory": current * mib}}
                with (patch.object(release, "run", return_value=str(peak * mib)),
                      patch.object(Path, "read_text", return_value="MemTotal: 1879084 kB")):
                    if expected is None:
                        with self.assertRaises(ValueError):
                            release.configure_memory(env, previous, app)
                        self.assertNotIn("CAMNECT_APP_MEMORY_BYTES", env)
                    else:
                        release.configure_memory(env, previous, app)
                        self.assertEqual(env["CAMNECT_APP_MEMORY_BYTES"], str(expected * mib))

    def test_ocr_transport_probe_runs_with_a_validation_response(self):
        import urllib.error
        error = urllib.error.HTTPError("http://localhost/suggest", 400, "Invalid draft", {}, None)
        with patch("urllib.request.urlopen", side_effect=error):
            exec(compile(release.OCR_TRANSPORT_CHECK, "ocr-probe", "exec"), {})

    def test_bootstrap_without_previous_container(self):
        with tempfile.TemporaryDirectory() as tmp, contextlib.chdir(tmp):
            stage = Path("incoming") / ("a" * 40)
            Path(".env.prod").touch()
            Path("reader").write_text("package")
            retained = Path("incoming") / ("b" * 40)
            retained.mkdir(parents=True)
            (retained / "note").write_text("keep")
            for name in release.FILES:
                source = stage / name
                source.parent.mkdir(parents=True, exist_ok=True)
                source.write_text("release")
            with (patch.object(release, "READER", "reader"),
                  patch.object(release, "CHECKSUM", release.digest("reader")),
                  patch.object(release, "configure_memory") as memory,
                  patch.object(release, "run", return_value=""),
                  patch.dict(os.environ, {"CAMNECT_SERVER_IMAGE": "repo@sha256:" + "a" * 64}),
                  patch.object(release, "compose"),
                  patch.object(release, "ready")):
                release.release(stage)
            self.assertFalse(memory.call_args.args[2])
            self.assertTrue(Path(".camnect-release.json").exists())
            self.assertFalse(stage.exists())
            self.assertEqual((retained / "note").read_text(), "keep")

    def test_restart_loads_the_recorded_digest_and_memory(self):
        with tempfile.TemporaryDirectory() as tmp, contextlib.chdir(tmp):
            image = "registry.example:5000/team/camnect-server@sha256:" + "f" * 64
            Path(".camnect-release.json").write_text(json.dumps(
                {"app_digest": image, "CAMNECT_APP_MEMORY_BYTES": "123", "unknown": "ignore"}))
            with patch.object(release, "compose") as compose, patch.object(release, "ready"):
                release.restart_current()
            env = compose.call_args.args[0]
            self.assertEqual((env["CAMNECT_SERVER_IMAGE"], env["CAMNECT_APP_MEMORY_BYTES"]), (image, "123"))
            self.assertNotIn("unknown", env)

    def test_restart_rejects_invalid_image_before_compose(self):
        digest = "@sha256:" + "f" * 64
        with tempfile.TemporaryDirectory() as tmp, contextlib.chdir(tmp), patch.object(release, "compose") as compose:
            for image in ("camnect-server:latest", "camnect-server@sha256:abc", "bad name" + digest,
                          "bad\tname" + digest, "bad\\name" + digest, "bad@name" + digest):
                with self.subTest(image=image):
                    Path(".camnect-release.json").write_text(json.dumps({"app_digest": image}))
                    with self.assertRaisesRegex(ValueError, "immutable app image"):
                        release.restart_current()
            compose.assert_not_called()

    def test_termination_interrupts_readiness_immediately(self):
        with patch.object(release.time, "sleep") as sleep:
            with self.assertRaises(release.ReleaseInterrupted):
                release.wait_for(lambda: release.interrupt(15, None), 3)
            sleep.assert_not_called()

    def test_first_ocr_enable_requires_provisioned_digest(self):
        with self.assertRaisesRegex(ValueError, "full SHA-256"):
            release.configure_ocr({"CAMNECT_OCR_MODE": "enabled"}, {}, "", Path("."))

    def test_failed_readiness_restores_previous_files_and_pinned_image(self):
        with tempfile.TemporaryDirectory() as tmp, contextlib.chdir(tmp):
            stage = Path("incoming/test")
            Path(".env.prod").touch()
            for name in release.FILES:
                source = stage / name
                source.parent.mkdir(parents=True, exist_ok=True)
                source.write_text("new")
            for name in release.FILES[:2]:
                target = Path(name)
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_text("old")
            Path("reader").write_text("package")
            app = {"State": {"Running": True}, "Image": "sha256:old",
                   "NetworkSettings": {"Ports": {}}}
            switches = []

            def compose(env, *args, output=False):
                if "ps" in args:
                    return ""
                if "up" in args:
                    switches.append((Path(release.COMPOSE).read_text(), env["CAMNECT_SERVER_IMAGE"]))

            with (patch.object(release, "READER", "reader"),
                  patch.object(release, "CHECKSUM", release.digest("reader")),
                  patch.object(release, "configure_memory"),
                  patch.object(release, "run", return_value=json.dumps([app])),
                  patch.object(release, "compose", side_effect=compose),
                  patch.dict(os.environ, {"CAMNECT_SERVER_IMAGE": "new@sha256:abc"}),
                  patch.object(release, "ready", side_effect=[RuntimeError("unready"), None]) as ready,
                  contextlib.redirect_stderr(io.StringIO())):
                with self.assertRaisesRegex(RuntimeError, "unready"):
                    release.release(stage)
            self.assertEqual(switches, [("new", "new@sha256:abc"), ("old", "camnect-release-rollback:old")])
            self.assertIn("8080/api/activity", ready.call_args.args[1])
            self.assertEqual(Path(release.FILES[1]).read_text(), "old")
            self.assertFalse(Path(release.FILES[2]).exists())
