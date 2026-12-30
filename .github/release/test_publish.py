import hashlib
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import publish

TAG = "v0.2.7+26.4.1"
NAME = "sponge-planner-0.2.7+26.4.1.jar"


class ReleaseTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.path = Path(self.temp.name) / NAME
        self.manifest = {"id": "sponge-planner", "environment": "client", "version": TAG[1:],
                         "depends": {"minecraft": "26.4.1", "java": ">=25", "fabricloader": ">=0.20.1", "fabric-api": "*"},
                         "suggests": {"modmenu": "*", "cloth-config": "*"}}
        self.make_jar()
        self.item = publish.artifact(self.path, TAG)
        self.release = {"id": 42, "tag_name": TAG, "draft": False, "prerelease": False,
                        "published_at": "2026-12-30", "name": "Sponge Planner 0.2.7", "body": "Release notes"}
        self.version = {"id": "Ab12Cd34", "project_id": publish.PROJECT, "version_number": TAG[1:],
                        "game_versions": ["26.4.1"], "loaders": ["fabric"], "status": "listed",
                        "version_type": "release", "environment": "client_only",
                        "dependencies": self.item["dependencies"], "files": [
                            {"filename": NAME, "size": self.item["size"], "primary": True,
                             "hashes": {"sha1": self.item["sha1"], "sha512": self.item["sha512"]},
                             "url": f"{publish.CDN}/data/{publish.PROJECT}/versions/Ab12Cd34/{NAME}"}]}
        self.env = patch.dict(os.environ, {"GITHUB_REPOSITORY": publish.REPO, "GH_TOKEN": "mock-gh",
                                          "MODRINTH_TOKEN": "mock-modrinth"})
        self.env.start()
        self.addCleanup(self.env.stop)

    def make_jar(self, probe=False):
        with zipfile.ZipFile(self.path, "w") as jar:
            jar.writestr("fabric.mod.json", json.dumps(self.manifest))
            jar.writestr("com/agentkosticka/spongeplanner/SpongePlanner.class", b"fixture")
            if probe:
                jar.writestr("com/agentkosticka/spongeplanner/GameProbe.class", b"test")

    def test_artifact_checks_id_version_and_probe(self):
        self.assertEqual(self.item["sha256"], hashlib.sha256(self.path.read_bytes()).hexdigest())
        self.assertEqual([d["dependency_type"] for d in self.item["dependencies"]], ["required", "optional", "optional"])
        self.make_jar(probe=True)
        with self.assertRaises(publish.Failure):
            publish.artifact(self.path, TAG)
        self.manifest["version"] = "0.2.6+26.4.1"
        self.make_jar()
        with self.assertRaises(publish.Failure):
            publish.artifact(self.path, TAG)

    def test_tag_and_release_links(self):
        for tag in ("0.2.7+26.4.1", "v0.2.7+26.4.1-beta", "v0.2.7+26.4.1\n", "../master"):
            with self.assertRaises(publish.Failure):
                publish.parse_tag(tag)
        body = publish.link_body("Release notes", self.item, "Ab12Cd34")
        self.assertEqual(publish.notes(body), "Release notes")
        self.assertEqual(publish.link_body(body, self.item, "Ab12Cd34"), body)
        with self.assertRaises(publish.Failure):
            publish.link_body(body, self.item, "Dc34Ab12")

    def test_version_must_match_exact_file(self):
        self.assertEqual(publish.verify_version(self.version, self.item), "Ab12Cd34")
        self.version["files"][0]["hashes"]["sha1"] = "wrong"
        with self.assertRaises(publish.Failure):
            publish.verify_version(self.version, self.item)

    def setup_api(self, exists=False, ambiguous=False):
        state = {"created": exists, "posts": 0}
        def api(service, path, *, method="GET", token=None, body=None, content_type=None, raw=False):
            if service == publish.GITHUB:
                if method == "PATCH":
                    self.release["body"] = json.loads(body)["body"]
                return self.release.copy()
            if service == publish.CDN:
                self.assertIsNone(token)
                return self.item["data"]
            if path == f"/project/{publish.PROJECT}":
                return {"id": publish.PROJECT, "slug": "sponge-planner", "status": "approved"}
            if path == f"/project/{publish.PROJECT}/version":
                return [self.version] if state["created"] else []
            if method == "POST":
                self.assertEqual(path, "/version")
                state["posts"] += 1
                state["created"] = True
                self.assertIn(self.item["data"], body)
                if ambiguous:
                    raise publish.RequestFailure("test timeout")
                return self.version
            if path == "/version/Ab12Cd34":
                return self.version
            raise AssertionError((service, path, method))
        return state, api

    def test_publish_once_and_rerun(self):
        state, api = self.setup_api()
        with patch.object(publish, "request", side_effect=api):
            publish.publish(TAG, self.path)
            publish.publish(TAG, self.path)
        self.assertEqual(state["posts"], 1)
        self.assertIn("https://modrinth.com/mod/sponge-planner/version/Ab12Cd34", self.release["body"])

    def test_ambiguous_network_write_is_reconciled_without_repost(self):
        state, api = self.setup_api(ambiguous=True)
        with patch.object(publish, "request", side_effect=api):
            publish.publish(TAG, self.path)
        self.assertEqual(state["posts"], 1)

    def test_existing_version_conflict_stops(self):
        state, api = self.setup_api(exists=True)
        self.version["files"][0]["hashes"]["sha512"] = "different"
        with patch.object(publish, "request", side_effect=api), self.assertRaises(publish.Failure):
            publish.publish(TAG, self.path)
        self.assertEqual(state["posts"], 0)

    def test_missing_token_stops_before_network(self):
        with patch.dict(os.environ, {"MODRINTH_TOKEN": ""}), patch.object(publish, "request") as api:
            with self.assertRaises(publish.Failure):
                publish.publish(TAG, self.path)
            api.assert_not_called()


if __name__ == "__main__":
    unittest.main()
