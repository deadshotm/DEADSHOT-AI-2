import tempfile
import unittest
from pathlib import Path

from universal_project import sdk


class AndroidSdkDetectionTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.project = Path(self.temp.name)
        (self.project / "app").mkdir()
        self.output = self.project / "github-output"

    def tearDown(self):
        self.temp.cleanup()

    def write_gradle(self, content):
        (self.project / "app" / "build.gradle.kts").write_text(content, encoding="utf-8")

    def test_detects_sdk_and_native_toolchain_versions(self):
        self.write_gradle("""
android {
    compileSdk = 36
    ndkVersion = "29.0.13113456"
    defaultConfig {
        minSdk = 30
        targetSdk = 36
        externalNativeBuild {
            cmake { arguments += listOf("-DANDROID_PLATFORM=android-30") }
        }
    }
    externalNativeBuild {
        cmake { version = "3.31.6" }
    }
}
""")
        sdk(self.project, self.output)
        values = dict(
            line.split("=", 1)
            for line in self.output.read_text(encoding="utf-8").splitlines()
        )
        self.assertEqual("36", values["compile_sdk"])
        self.assertEqual("30", values["min_sdk"])
        self.assertEqual("36", values["target_sdk"])
        self.assertEqual("29.0.13113456", values["ndk_version"])
        self.assertEqual("3.31.6", values["cmake_version"])

    def test_rejects_min_sdk_above_target_sdk(self):
        self.write_gradle("""
android {
    compileSdk = 36
    defaultConfig {
        minSdk = 35
        targetSdk = 34
    }
}
""")
        with self.assertRaises(SystemExit):
            sdk(self.project, self.output)

    def test_rejects_mismatched_native_platform_and_min_sdk(self):
        self.write_gradle("""
android {
    compileSdk = 36
    defaultConfig {
        minSdk = 30
        targetSdk = 36
        externalNativeBuild {
            cmake { arguments += listOf("-DANDROID_PLATFORM=android-29") }
        }
    }
}
""")
        with self.assertRaises(SystemExit):
            sdk(self.project, self.output)

    def test_allows_projects_without_native_toolchain(self):
        self.write_gradle("""
android {
    compileSdk = 36
    defaultConfig {
        minSdk = 26
        targetSdk = 36
    }
}
""")
        sdk(self.project, self.output)
        values = dict(
            line.split("=", 1)
            for line in self.output.read_text(encoding="utf-8").splitlines()
        )
        self.assertEqual("", values["ndk_version"])
        self.assertEqual("", values["cmake_version"])


if __name__ == "__main__":
    unittest.main()
