import unittest
from bundle_tts_assets import apk_safe_asset_path

class AaptSafeAssetPathTests(unittest.TestCase):
    def test_terminal_gz_is_replaced_without_changing_directory(self):
        self.assertEqual("onnx/decoder.onnx.gzasset",
                         apk_safe_asset_path("onnx/decoder.onnx.gz"))

    def test_non_gzip_asset_paths_are_unchanged(self):
        self.assertEqual("onnx/tiny-swara-int8.onnx",
                         apk_safe_asset_path("onnx/tiny-swara-int8.onnx"))
        self.assertEqual("README.md", apk_safe_asset_path("README.md"))

    def test_only_terminal_gz_suffix_is_rewritten(self):
        self.assertEqual("folder/name.gz.backup",
                         apk_safe_asset_path("folder/name.gz.backup"))

if __name__ == "__main__":
    unittest.main()
