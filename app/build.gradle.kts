import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters

plugins {
	alias(libs.plugins.android.application)
	alias(libs.plugins.kotlin.compose)
	alias(libs.plugins.kotlin.serialization)
	alias(libs.plugins.ksp)
}

val phoneArm64 = providers.gradleProperty("phoneArm64").map(String::toBoolean).getOrElse(false)
val onlyAbi: String? = providers.gradleProperty("labAbi").orNull ?: if (phoneArm64) "arm64-v8a" else null
val clashMinSdk = providers.gradleProperty("clashMinSdk").get().toInt()
val allAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")

fun Project.exec(command: String): String =
	providers
		.exec {
			commandLine(command.split(" "))
		}.standardOutput.asText
		.get()
		.trim()

fun env(key: String): String? = System.getenv(key).let { if (it.isNullOrEmpty()) null else it }

/**
 * Kaser Nodes versions come from the release tag: the workflow sets NODES_VERSION and
 * NODES_VERSION_CODE, and a local build falls back to a dev label.
 */
val releaseVersionName = env("NODES_VERSION")
val versionNameValue: String = releaseVersionName ?: "1.0.0.dev.${exec("git rev-parse --short HEAD")}"
val versionCodeValue: Int = env("NODES_VERSION_CODE")?.toIntOrNull() ?: exec("git rev-list --count HEAD").toInt()
val isDevVersion = releaseVersionName == null

/**
 * Resolves the version of the Android component of `rustls-platform-verifier`
 * from the Cargo lockfile: the Kotlin half must match the Rust crate exactly.
 */
abstract class RustlsPlatformVerifierVersion : ValueSource<String, RustlsPlatformVerifierVersion.Params> {
	interface Params : ValueSourceParameters {
		val lockFile: RegularFileProperty
	}

	companion object {
		const val CRATE_NAME = "rustls-platform-verifier-android"
	}

	override fun obtain(): String {
		val version =
			parameters.lockFile.get().asFile.readLines().let { lines ->
				val nameIdx = lines.indexOfFirst { it.trim() == "name = \"$CRATE_NAME\"" }
				if (nameIdx < 0) {
					null
				} else {
					lines
						.drop(nameIdx + 1)
						.firstOrNull { it.trimStart().startsWith("version = ") }
						?.substringAfter('"', "")
						?.substringBefore('"', "")
						?.takeIf { it.isNotEmpty() }
				}
			}
		return version ?: error("$CRATE_NAME not found in Cargo.lock")
	}
}

val rustlsPlatformVerifierVersion =
	providers.of(RustlsPlatformVerifierVersion::class.java) {
		parameters.lockFile.set(layout.projectDirectory.file("../uniffi/Cargo.lock"))
	}

configurations.configureEach {
	resolutionStrategy.eachDependency {
		if (requested.group == "org.rustls" && requested.name == "rustls-platform-verifier") {
			useVersion(rustlsPlatformVerifierVersion.get())
			because("the Kotlin component must match the version of the ${RustlsPlatformVerifierVersion.CRATE_NAME} Rust crate")
		}
	}
}

android {
	ndkVersion = providers.gradleProperty("clashNdkVersion").get()
	buildToolsVersion = rootProject.extra["buildToolsVersion"] as String
	val keystore = env("KEYSTORE_FILE")

	namespace = "rs.clash.android"
	compileSdk {
		version =
			release(providers.gradleProperty("clashCompileSdk").get().toInt()) {
				minorApiLevel = providers.gradleProperty("clashCompileSdkMinor").get().toInt()
			}
	}
	defaultConfig {
		applicationId = "com.kaser.nodes"
		minSdk = clashMinSdk
		targetSdk = 37
		versionCode = versionCodeValue
		versionName = versionNameValue
		buildConfigField("boolean", "TESTING_CHANNEL", isDevVersion.toString())
		buildConfigField("String", "UPDATE_REPOSITORY", "\"${env("GITHUB_REPOSITORY") ?: "wwwzozoatya2-jpg/kaser-nodes"}\"")

		resValue("string", "app_name", "Kaser Nodes")
		resValue("string", "app_ver", versionNameValue)

		testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
		ndk {
			abiFilters.addAll(if (onlyAbi != null) setOf(onlyAbi) else allAbis.toSet())
		}
		proguardFiles(
			getDefaultProguardFile("proguard-android-optimize.txt"),
			"proguard-rules.pro",
		)
	}

	signingConfigs {
		if (keystore == null) {
			return@signingConfigs
		}
		create("release") {
			storeFile = file(keystore)
			storePassword = env("KEYSTORE_PASSWORD")
			keyAlias = env("KEY_ALIAS")
			keyPassword = env("KEY_PASSWORD")
		}
	}

	buildTypes {
		release {
			// Kaser Nodes ships without a crash reporting backend.
			buildConfigField("boolean", "FIREBASE_ENABLED", "false")
			isMinifyEnabled = true
			isShrinkResources = true
			signingConfig = if (keystore != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
		}
		debug {
			buildConfigField("boolean", "FIREBASE_ENABLED", "false")
			isMinifyEnabled = false
			if (keystore == null) {
				applicationIdSuffix = ".dev"
			}
		}
	}
	compileOptions {
		sourceCompatibility = JavaVersion.VERSION_25
		targetCompatibility = JavaVersion.VERSION_25
	}
	buildFeatures {
		buildConfig = true
		compose = true
		resValues = true
	}
	splits {
		abi {
			isEnable = onlyAbi == null && env("ANDROID_SPLIT_ABI_ENABLE") == "true"
			reset()
			include("arm64-v8a", "armeabi-v7a", "x86_64")
			isUniversalApk = env("ANDROID_SPLIT_ABI_UNIVERSAL_APK") == "true"
		}
	}
}

kotlin {
	jvmToolchain(25)
}

dependencies {
	implementation(libs.protobuf.lite)
	implementation(libs.kotlinx.serialization.json)
	implementation(project(":core"))
	// Kotlin half of `rustls-platform-verifier`; the version is pinned to the
	// `rustls-platform-verifier-android` crate by the resolution strategy above.
	implementation(libs.rustls.platform.verifier)
	implementation(platform(libs.androidx.compose.bom))
	implementation(libs.androidx.lifecycle.viewmodel.compose)
	implementation(libs.androidx.runtime.livedata)
	implementation(libs.androidx.core.ktx)
	implementation(libs.androidx.lifecycle.runtime.ktx)

	implementation(libs.androidx.activity.compose)
	implementation(libs.androidx.ui)
	implementation(libs.androidx.ui.graphics)
	implementation(libs.androidx.ui.tooling.preview)
	implementation(libs.androidx.material3)
	implementation(libs.androidx.material3.adaptive)
	implementation(libs.androidx.material3.navigation.suite)
	implementation(libs.androidx.material.icons.extended)
	implementation(libs.compose.destinations.core)

	// Daily feed refresh.
	implementation("androidx.work:work-runtime-ktx:2.10.0")

	ksp(libs.compose.destinations.ksp)

	testImplementation(libs.junit)
	testImplementation(libs.kotlinx.coroutines.test)
	androidTestImplementation(libs.androidx.junit)
	androidTestImplementation(libs.androidx.espresso.core)
	androidTestImplementation(platform(libs.androidx.compose.bom))
	androidTestImplementation(libs.androidx.ui.test.junit4)
	debugImplementation(libs.androidx.ui.tooling)
	debugImplementation(libs.androidx.ui.test.manifest)
}
