import org.gradle.process.ExecOperations
import javax.inject.Inject

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Une seule source pour le numéro de version : rust/Cargo.toml, comme pour la version Linux.
val cargoVersion = Regex("(?m)^version = \"([^\"]+)\"").find(rootProject.file("rust/Cargo.toml").readText())!!.groupValues[1]
val release = (findProperty("epistola.version") as String?) ?: cargoVersion

/** 2.0.0-alpha.3.2 donne 20000302, 2.0.0 donne 20009900 : toujours croissant. */
fun code(version: String): Int {
    val (numbers, pre) = version.split("-", limit = 2).let { it[0] to it.getOrNull(1) }
    val (major, minor, patch) = numbers.split(".").map(String::toInt)
    val steps = pre?.split(".")?.mapNotNull(String::toIntOrNull) ?: listOf(99)
    return ((major * 10 + minor) * 10 + patch) * 100_000 + steps[0] * 100 + (steps.getOrNull(1) ?: 0)
}

// La clé de signature vient de l'extérieur : jamais dans le dépôt.
val keyFile = System.getenv("EPISTOLA_KEYSTORE")?.let(::File)?.takeIf(File::exists)

android {
    namespace = "io.github.mrp1xel.epistola2"
    compileSdk = 36
    ndkVersion = "28.2.13676358"
    defaultConfig {
        applicationId = "io.github.mrp1xel.epistola2"
        minSdk = 26
        targetSdk = 36
        versionCode = code(release)
        versionName = release
    }
    signingConfigs {
        if (keyFile != null) create("release") {
            storeFile = keyFile
            storePassword = System.getenv("EPISTOLA_KEYSTORE_PASSWORD")
            keyAlias = "epistola"
            keyPassword = System.getenv("EPISTOLA_KEYSTORE_PASSWORD")
        }
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    androidResources { localeFilters += listOf("fr") }
    packaging { resources { excludes += "META-INF/{AL2.0,LGPL2.1}" } }
    testOptions { unitTests.isIncludeAndroidResources = true }
    lint { disable += "ObsoleteLintCustomCheck" }
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

// --- Cœur Rust ---------------------------------------------------------------

abstract class Cargo @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Internal abstract val crate: DirectoryProperty
    @get:Input abstract val commands: ListProperty<List<String>>
    @get:Input abstract val variables: MapProperty<String, String>
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction
    fun run() {
        output.get().asFile.deleteRecursively()
        output.get().asFile.mkdirs()
        for (c in commands.get()) exec.exec {
            workingDir = crate.get().asFile
            environment(variables.get())
            commandLine(c)
        }
    }
}

val rust = rootProject.layout.projectDirectory.dir("rust")
val rustSources = fileTree(rust) { include("Cargo.toml", "Cargo.lock", "uniffi.toml", "src/**") }
// Tous les processeurs d'Android ; -Pepistola.abis=arm64-v8a va plus vite pour un essai.
val abis = ((findProperty("epistola.abis") as String?) ?: "arm64-v8a,armeabi-v7a,x86_64").split(",")

/** Bibliothèques pour le téléphone. */
val cargoLibraries by tasks.registering(Cargo::class) {
    crate = rust
    sources.from(rustSources)
    output = layout.buildDirectory.dir("rust/jni")
    variables.put("ANDROID_NDK_HOME", androidComponents.sdkComponents.ndkDirectory.map { it.asFile.path })
    commands.add(listOf("cargo", "ndk", "--platform", "26") + abis.flatMap { listOf("-t", it) } + listOf("-o", output.get().asFile.path, "build", "--release", "--locked"))
}

/** Le même cœur pour cet ordinateur : il sert aux tests, et à écrire son accès en Kotlin. */
val cargoHost by tasks.registering(Cargo::class) {
    crate = rust
    sources.from(rustSources)
    output = layout.buildDirectory.dir("rust/host")
    val target = rust.dir("target/debug").asFile
    val library = System.mapLibraryName("epistola_mobile")
    commands.add(listOf("cargo", "build", "--locked", "--features", "bindgen"))
    commands.add(listOf(target.resolve("uniffi-bindgen").path, "generate", "--library", target.resolve(library).path, "--language", "kotlin", "--no-format", "--out-dir", output.get().dir("kotlin").asFile.path))
    commands.add(listOf("cp", target.resolve(library).path, output.get().asFile.path))
}

/** L'aide et les nouveautés embarquées sont celles du dépôt. */
val documents by tasks.registering(Sync::class) {
    from(rootProject.file("docs/aide.md"), rootProject.file("CHANGELOG.md"))
    from(rootProject.file("docs/aide")) { into("aide") }
    into(layout.buildDirectory.dir("documents"))
}

android.sourceSets["main"].apply {
    java.srcDir(layout.buildDirectory.dir("rust/host/kotlin"))
    jniLibs.srcDir(layout.buildDirectory.dir("rust/jni"))
    assets.srcDir(layout.buildDirectory.dir("documents"))
}
tasks.matching { it.name.startsWith("compile") && it.name.endsWith("Kotlin") }.configureEach { dependsOn(cargoHost) }
tasks.matching { it.name.contains("JniLibFolders") || it.name.contains("NativeLibs") }.configureEach { dependsOn(cargoLibraries) }
tasks.matching { it.name.contains("Assets") || it.name.contains("Lint", ignoreCase = true) }.configureEach { dependsOn(documents, cargoHost) }
tasks.withType<Test>().configureEach {
    dependsOn(cargoHost)
    systemProperty("jna.library.path", layout.buildDirectory.dir("rust/host").get().asFile.path)
    systemProperty("epistola.captures", (findProperty("epistola.captures") as String?) ?: "")
    maxHeapSize = "3g"
    // Où Robolectric prend ses images d'Android, si Maven Central n'est pas joignable.
    (findProperty("epistola.maven") as String?)?.let { systemProperty("robolectric.dependency.repo.url", it) }
}

dependencies {
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-process:2.9.4")
    implementation("androidx.work:work-runtime:2.10.5")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    // Connexion aux comptes Google du téléphone.
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("net.java.dev.jna:jna:5.18.1")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation(platform("androidx.compose:compose-bom:2025.10.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
