import javax.inject.Inject
import org.gradle.process.ExecOperations

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

/** Builds the diagram canvas, a web page both apps share, into the assets. Needs `npm install` in windows/ once. */
abstract class BuildCanvas @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Internal abstract val folder: DirectoryProperty
    @get:OutputDirectory abstract val assets: DirectoryProperty

    @TaskAction fun build() {
        exec.exec {
            workingDir = folder.get().asFile
            commandLine("node", "node_modules/vite/bin/vite.js", "build", "--mode", "android", "--logLevel", "error", "--emptyOutDir", "--outDir", assets.dir("canvas").get())
        }
    }
}
val buildCanvas = tasks.register<BuildCanvas>("buildCanvas") {
    val windows = rootProject.layout.projectDirectory.dir("windows")
    folder = windows
    sources.from(windows.dir("src"), windows.files("canvas.html", "vite.config.js", "package-lock.json"))
}
androidComponents.onVariants { it.sources.assets?.addGeneratedSourceDirectory(buildCanvas, BuildCanvas::assets) }

android {
    namespace = "dev.quiet.notes"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.quiet.notes"
        minSdk = 26 // variable fonts
        targetSdk = 36
        versionCode = 8
        versionName = "0.8"
    }
    buildTypes {
        // ponytail: signed with the debug key of the PC that builds it. Changing it means reinstalling; do that before any app store.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    implementation("sh.calvin.reorderable:reorderable:3.1.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517") // android.jar only stubs org.json
}
