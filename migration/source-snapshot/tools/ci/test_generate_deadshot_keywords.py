import unittest
from pathlib import Path
from unittest.mock import patch

import generate_deadshot_keywords as generator

from generate_deadshot_keywords import build_keyword_line, validate_keyword_file


class DeadshotKeywordGenerationTests(unittest.TestCase):
    def setUp(self):
        self.vocabulary = {"▁", "▁DE", "AD", "SH", "OT", "FORE", "VER"}

    def test_builds_bpe_phrase_without_non_bpe_suffix(self):
        value = build_keyword_line(["▁DE", "AD", "SH", "OT"], self.vocabulary)
        self.assertEqual("▁DE AD SH OT\n", value)
        self.assertTrue(validate_keyword_file(value, self.vocabulary))

    def test_rejects_piece_not_in_model_vocabulary(self):
        with self.assertRaisesRegex(ValueError, "absent from tokens.txt"):
            build_keyword_line(["▁DE", "AD", "MISSING"], self.vocabulary)

    def test_rejects_phrase_without_word_boundary(self):
        with self.assertRaisesRegex(ValueError, "word-boundary"):
            build_keyword_line(["DE", "AD"], self.vocabulary)

    def test_validator_rejects_multiple_keyword_entries(self):
        self.assertFalse(
            validate_keyword_file(
                "▁DE AD SH OT\nFORE VER\n",
                self.vocabulary,
            )
        )

    def test_download_retries_only_transient_network_errors(self):
        destination = Path("deadshot-test-archive.tar.bz2")
        outcomes = [
            RuntimeError("Could not download pinned KWS archive: connection refused"),
            RuntimeError("Could not download pinned KWS archive: timed out"),
            None,
        ]
        calls = []

        def fake_download(path):
            calls.append(path)
            outcome = outcomes.pop(0)
            if outcome is not None:
                raise outcome

        with patch.object(generator, "_download_pinned_archive_once", side_effect=fake_download), \
             patch.object(generator.time, "sleep") as sleep:
            generator.download_pinned_archive(destination)

        self.assertEqual(3, len(calls))
        self.assertEqual([5, 10], [call.args[0] for call in sleep.call_args_list])

    def test_download_does_not_retry_integrity_mismatch(self):
        destination = Path("deadshot-test-archive.tar.bz2")
        with patch.object(
            generator,
            "_download_pinned_archive_once",
            side_effect=RuntimeError("KWS archive integrity check failed: sha256 mismatch"),
        ) as download, patch.object(generator.time, "sleep") as sleep:
            with self.assertRaisesRegex(RuntimeError, "integrity check failed"):
                generator.download_pinned_archive(destination)
        download.assert_called_once()
        sleep.assert_not_called()

    def test_validator_rejects_plain_text_and_at_suffix(self):
        self.assertFalse(validate_keyword_file("DEADSHOT\n", self.vocabulary))
        self.assertFalse(
            validate_keyword_file("▁DE AD SH OT @DEADSHOT\n", self.vocabulary)
        )


if __name__ == "__main__":
    unittest.main()
