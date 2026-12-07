// OSYR for phones. Python comes from python.org's Android build (scripts/fetch-python.sh), the Falken host
// and applications from OSYR's synced copy (scripts/falken-sync.sh); see docs/PLAN.md, section 3.
plugins {
    id("com.android.application")
}

val pythonVersion = "3.14"
val pythonPrefix = file(findProperty("osyr.pythonPrefix") ?: "${rootDir}/third_party/python/prefix")
if (!file("$pythonPrefix/lib/libpython$pythonVersion.so").exists()) {
    throw GradleException("No Python for Android in $pythonPrefix: run scripts/fetch-python.sh")
}

// The problem report's upload token: read at build time from local/diag.token (gitignored; scripts/diag-token.sh
// copies it from OSYR's checkout). Without it the build works and the app says reports are not set up.
val diagToken = rootProject.file("local/diag.token").takeIf { it.isFile }?.readText()?.trim().orEmpty()
if (!Regex("[A-Za-z0-9._~+/=-]*").matches(diagToken)) throw GradleException("local/diag.token has characters a token does not have")

android {
    namespace = "org.ccmai.osyr"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "org.ccmai.osyr"
        minSdk = 29
        targetSdk = 36
        versionCode = 13
        versionName = "0.1.0-dev10"
        buildConfigField("String", "DIAG_URL", "\"https://ccmai.org/osyr-diag/upload\"")
        buildConfigField("String", "DIAG_TOKEN", "\"$diagToken\"")
        ndk { abiFilters += "arm64-v8a" }
    }

    buildFeatures { buildConfig = true }

    // The launcher (libpylaunch.so) is a program, not a library: Android lets an app run programs only from
    // the folder its native libraries are unpacked to, so they must be unpacked at install.
    packaging { jniLibs { useLegacyPackaging = true } }

    // By default folders starting with "_" are left out of the assets (zipfile/_path, __phello__…).
    androidResources { ignoreAssetsPattern = "!.svn:!.git:!.ds_store" }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// The python3 program: Py_BytesMain linked against libpython, built with the NDK's clang.
val ndkDir = androidComponents.sdkComponents.ndkDirectory
val launcherDir = layout.buildDirectory.dir("launcher")
val buildLauncher = tasks.register<Exec>("buildPythonLauncher") {
    val src = file("src/main/c/launcher.c")
    val out = launcherDir.get().file("arm64-v8a/libpylaunch.so").asFile
    inputs.file(src)
    outputs.file(out)
    doFirst {
        out.parentFile.mkdirs()
        executable = "${ndkDir.get()}/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang"
    }
    args( "-O2", "-fPIE", "-pie", "-Wl,-z,max-page-size=16384",
        "-I$pythonPrefix/include/python$pythonVersion", "-L$pythonPrefix/lib", "-lpython$pythonVersion",
        "-o", out.path, src.path,
    )
}

abstract class GenerateTask : Sync() {
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
}

androidComponents.onVariants { variant ->
    val cap = variant.name.replaceFirstChar(Char::uppercase)
    variant.sources.jniLibs!!.addGeneratedSourceDirectory(
        tasks.register<GenerateTask>("generate${cap}PythonLibs") {
            dependsOn(buildLauncher)
            into(outputDir)
            into("arm64-v8a") {
                from("$pythonPrefix/lib") {
                    include("libpython$pythonVersion.so", "lib*_python.so")
                }
                from(launcherDir.get().dir("arm64-v8a"))
            }
        }, GenerateTask::outputDir)

    variant.sources.assets!!.addGeneratedSourceDirectory(
        tasks.register<GenerateTask>("generate${cap}PythonAssets") {
            into(outputDir)
            into("python/lib/python$pythonVersion") {
                from("$pythonPrefix/lib/python$pythonVersion")
                exclude(
                    "**/__pycache__", "test/**", "idlelib/**", "tkinter/**", "turtledemo/**", "turtle.py",
                    "ensurepip/**", "lib2to3/**", "pydoc_data/**", "__phello__/**", "config-*/**", "site-packages/**",
                )
            }
            into("falken") { from("src/main/falken") { exclude("**/__pycache__") } }
            into("osyr") { from("src/main/python") { exclude("**/__pycache__") } }
            into("osyr-lib") { from("src/main/osyr-lib") { exclude("**/__pycache__") } }  // the osyr package, filled by a script
            into("vendor") { from("${rootDir}/third_party/vendor") { include("tzdata/**") } }
        }, GenerateTask::outputDir)
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")  // the real org.json: Android's is a stub on the JVM
}
