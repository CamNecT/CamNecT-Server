import copy
import fnmatch
import json
import pathlib
import subprocess
import sys
import tempfile
import unittest

import private_storage_plan as plan


class PrivateStoragePlanTest(unittest.TestCase):
    def setUp(self):
        self.bucket = "arn:aws:s3:::example-private-store"
        self.distribution = "arn:aws:cloudfront::" + "0" * 12 + ":distribution/EXAMPLE"
        self.prefix = "example/uploads"
        self.scope = self.bucket + "/" + self.prefix
        self.allow = {"Sid": "Existing", "Effect": "Allow",
                      "Principal": {"Service": plan.CLOUDFRONT}, "Action": "s3:GetObject",
                      "Resource": self.scope + "/*",
                      "Condition": {"StringEquals": {"AWS:SourceArn": self.distribution}}}
        self.policy = {"Version": "2012-10-17", "Statement": [self.allow, {"Sid": "Other"}]}
        self.lifecycle = {"Rules": [
            {"ID": "OldTemp", "Status": "Enabled", "Filter": {"Prefix": "temp/"}, "Expiration": {"Days": 1}},
            {"ID": "Other", "Status": "Disabled", "Prefix": "archive/", "Expiration": {"Days": 30}},
        ], "TransitionDefaultMinimumObjectSize": "all_storage_classes_128K"}

    def proposal(self, config):
        return plan.policy_plan(config, self.bucket, self.distribution, self.prefix)

    def test_preserves_existing_statements_and_accepts_export_wrapper(self):
        snapshot = copy.deepcopy(self.policy)
        result = self.proposal({"Policy": json.dumps(self.policy)})
        self.assertEqual(snapshot["Statement"], result["Statement"][:-1])
        self.assertEqual(snapshot, self.policy)
        self.assertEqual(result, self.proposal(result))
        deny = result["Statement"][-1]
        self.assertEqual({"Service": plan.CLOUDFRONT}, deny["Principal"])
        self.assertEqual({"StringEquals": {"AWS:SourceArn": self.distribution}}, deny["Condition"])
        self.assertEqual(["s3:GetObject", "s3:GetObjectVersion"], deny["Action"])

    def test_private_originals_and_all_temporary_uploads_match_without_public_previews(self):
        deny = self.proposal(self.policy)["Statement"][-1]["Resource"]
        def matches(key):
            return any(fnmatch.fnmatchcase(self.scope + "/" + key, path) for path in deny)
        for key in ("temp/profile/user-4/images/new.png", "verification/submission-8/documents/id.pdf",
                    "reports/user-4/report-2/evidence/file.png", "portfolio/user-4/portfolio-5/assets/report.pdf",
                    "community/posts/post-3/attachments/second.png", "activity/activities/activity-9/attachments/poster.pdf"):
            self.assertTrue(matches(key), key)
        for key in ("profile/user-4/images/avatar.png", "portfolio/user-4/portfolio-5/thumbnail/cover.jpg",
                    "activity/activities/activity-9/thumbnail/poster.jpg", "community/posts/post-3/thumbnail/header.png",
                    "activity/imports/konkuk-4084/notice/poster.png"):
            self.assertFalse(matches(key), key)

    def test_can_add_signed_portfolio_previews_after_phase_one_without_reopening_them(self):
        phase_one = self.proposal(self.policy)
        phase_two = plan.policy_plan(phase_one, self.bucket, self.distribution, self.prefix, True)
        self.assertEqual(phase_one["Statement"], phase_two["Statement"][:-1])
        preview = phase_two["Statement"][-1]["Resource"][0]
        self.assertTrue(fnmatch.fnmatchcase(self.scope + "/portfolio/user-1/portfolio-2/thumbnail/cover.png", preview))
        self.assertFalse(fnmatch.fnmatchcase(self.scope + "/portfolio/default/default.png", preview))
        self.assertFalse(fnmatch.fnmatchcase(self.scope + "/community/posts/post-3/thumbnail/header.png", preview))
        self.assertEqual(phase_two, self.proposal(phase_two))
        self.assertEqual(phase_two, plan.policy_plan(phase_two, self.bucket, self.distribution, self.prefix, True))

    def test_refuses_wrong_distribution_prefix_and_statement_id_collision(self):
        changed = copy.deepcopy(self.policy)
        changed["Statement"][0]["Condition"] = {}
        with self.assertRaises(ValueError):
            self.proposal(changed)
        with self.assertRaises(ValueError):
            plan.policy_plan(self.policy, self.bucket, self.distribution, "wrong")
        changed = self.proposal(self.policy)
        changed["Statement"][-1]["Action"] = "s3:GetObject"
        with self.assertRaises(ValueError):
            self.proposal(changed)

    def test_adds_only_one_day_current_expiration_and_keeps_all_old_configuration(self):
        snapshot = copy.deepcopy(self.lifecycle)
        result = plan.lifecycle_plan(self.lifecycle, self.prefix, "OldTemp")
        self.assertEqual(snapshot, self.lifecycle)
        self.assertEqual(snapshot["Rules"], result["Rules"][:-1])
        self.assertEqual(snapshot["TransitionDefaultMinimumObjectSize"], result["TransitionDefaultMinimumObjectSize"])
        rule = result["Rules"][-1]
        self.assertEqual({"Prefix": "example/uploads/temp/"}, rule["Filter"])
        self.assertEqual({"Days": 1}, rule["Expiration"])
        self.assertEqual(result, plan.lifecycle_plan(result, self.prefix, "OldTemp"))

    def test_rejects_unsafe_prefix_conflicting_ttl_and_wrong_source_rule(self):
        for prefix in ("", "/", ".../../app", "app/*", "app//scope"):
            with self.subTest(prefix=prefix), self.assertRaises(ValueError):
                plan.lifecycle_plan(self.lifecycle, prefix, "OldTemp")
        conflict = copy.deepcopy(self.lifecycle)
        conflict["Rules"].append({"ID": "Special", "Status": "Enabled", "Prefix": self.prefix + "/temp/",
                                  "Expiration": {"Days": 12}})
        with self.assertRaises(ValueError):
            plan.lifecycle_plan(conflict, self.prefix, "OldTemp")
        with self.assertRaises(ValueError):
            plan.lifecycle_plan(self.lifecycle, self.prefix, "Other")

    def test_cli_writes_only_stdout_and_rejects_duplicate_json(self):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory, "source.json")
            original = json.dumps(self.lifecycle)
            path.write_text(original, encoding="utf-8")
            command = [sys.executable, str(pathlib.Path(plan.__file__)), "lifecycle", "--existing", str(path),
                       "--source-rule-id", "OldTemp", "--prefix", self.prefix]
            output = subprocess.run(command, capture_output=True, text=True, check=True)
            self.assertEqual(3, len(json.loads(output.stdout)["Rules"]))
            self.assertEqual(original, path.read_text(encoding="utf-8"))
            path.write_text('{"Rules": [], "Rules": []}', encoding="utf-8")
            refused = subprocess.run(command, capture_output=True, text=True)
            self.assertNotEqual(0, refused.returncode)
            self.assertEqual("", refused.stdout)


if __name__ == "__main__":
    unittest.main()
