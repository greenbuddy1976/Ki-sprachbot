pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    mavenCentral()
    // sherpa-onnx is not on Maven Central; fetch the official AAR from its GitHub releases.
    ivy {
      url = uri("https://github.com/k2-fsa/sherpa-onnx/releases/download")
      patternLayout { artifact("v[revision]/[module]-[revision].[ext]") }
      metadataSources { artifact() }
      content { includeGroup("com.k2fsa.sherpa.onnx") }
    }
  }
}
rootProject.name = "PlauderKI"
include(":app")
