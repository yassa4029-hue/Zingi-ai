import java.util.Properties
import java.io.FileInputStream

plugins {
    alias(libs.plugins.android.application)
}

// Signing values are read from environment variables first (NOVA_KEYSTORE_FILE,
// NOVA_KEYSTORE_PASSWORD, NOVA_KEY_ALIAS, NOVA_KEY_PASSWORD), then from an optional
// properties file located OUTSIDE the project (path in NOVA_SIGNING_PROPS, or
// ~/.nova/signing.properties). Nothing secret lives in the repository.
fun signingValue(envName: String, propKey: String, props: Properties): String? =
    System.getenv(envName)?.takeIf { it.isNotBlank() } ?: props.getProperty(propKey)?.takeIf { it.isNotBlank() }

val signingPropsFile: File? = (System.getenv("NOVA_SIGNING_PROPS")?.let { File(it) }
    ?: File(System.getProperty("user.home"), ".nova/signing.properties")).takeIf { it.isFile }
val signingProps = Properties().apply {
    signingPropsFile?.let { f -> FileInputStream(f).use { load(it) } }
}

val novaStoreFile = signingValue("NOVA_KEYSTORE_FILE", "storeFile", signingProps)
val novaStorePassword = signingValue("NOVA_KEYSTORE_PASSWORD", "storePassword", signingProps)
val novaKeyAlias = signingValue("NOVA_KEY_ALIAS", "keyAlias", signingProps)
val novaKeyPassword = signingValue("NOVA_KEY_PASSWORD", "keyPassword", signingProps)
val hasValidSigningProps = listOf(novaStoreFile, novaStorePassword, novaKeyAlias, novaKeyPassword).all { it != null }

android {
    namespace = "com.example.novaai"
    compileSdk = 36 
    
    // disable linter
    lint {
        checkReleaseBuilds = false
    }
        
    signingConfigs {
        if (hasValidSigningProps) {
            create("release") {
                // Relative paths resolve against the project; absolute paths are used as-is.
                val path = novaStoreFile!!
                storeFile = File(path).let { if (it.isAbsolute) it else rootProject.file(path) }
                storePassword = novaStorePassword
                keyAlias = novaKeyAlias
                keyPassword = novaKeyPassword
            }
        }
    }

    defaultConfig {
        applicationId = "com.example.novaai"
        minSdk = 21 
        targetSdk = 36  
        versionCode = 1
        versionName = "1.0"
        
        vectorDrawables { 
            useSupportLibrary = true
        }
    }
    
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17 
        targetCompatibility = JavaVersion.VERSION_17 
    }

    buildTypes {
        release {
            if (hasValidSigningProps) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        viewBinding = true
        
    }
    packaging {
        resources {
            resources.excludes.add("/META-INF/{AL2.0,LGPL2.1}")
            resources.excludes.add("META-INF/kotlinx_coroutines_core.version")

            // The part below is only needed for compose builds.
            // This packaging block is required to solve interdependency conflicts.
            // They arise only when using local maven repo, so I suppose online repos have some way of solving such issues.

            // Caused by: com.android.builder.merge.DuplicateRelativeFileException: 4 files found with path 'commonMain/default/linkdata/module' from inputs:
            // - AndroidIDE\libs_source\gradle\localMvnRepository\androidx\collection\collection\1.4.2\collection-1.4.2.jar
            // - AndroidIDE\libs_source\gradle\localMvnRepository\androidx\lifecycle\lifecycle-common\2.8.7\lifecycle-common-2.8.7.jar
            // - AndroidIDE\libs_source\gradle\localMvnRepository\androidx\annotation\annotation\1.8.1\annotation-1.8.1.jar
            // - AndroidIDE\libs_source\gradle\localMvnRepository\org\jetbrains\kotlinx\kotlinx-coroutines-core\1.7.3\kotlinx-coroutines-core-1.7.3.jar
            // And some others.
            resources.pickFirsts.add("nonJvmMain/default/linkdata/package_androidx/0_androidx.knm")
            resources.pickFirsts.add("nonJvmMain/default/linkdata/root_package/0_.knm")
            resources.pickFirsts.add("nonJvmMain/default/linkdata/module")

            resources.pickFirsts.add("nativeMain/default/linkdata/root_package/0_.knm")
            resources.pickFirsts.add("nativeMain/default/linkdata/module")

            resources.pickFirsts.add("commonMain/default/linkdata/root_package/0_.knm")
            resources.pickFirsts.add("commonMain/default/linkdata/module")
            resources.pickFirsts.add("commonMain/default/linkdata/package_androidx/0_androidx.knm")

            resources.pickFirsts.add("META-INF/kotlin-project-structure-metadata.json")

            resources.merges.add("commonMain/default/manifest")
            resources.merges.add("nonJvmMain/default/manifest")
            resources.merges.add("nativeMain/default/manifest")
        }
    }
    
}

tasks.withType<JavaCompile> {
    options.compilerArgs.add("-Xlint:deprecation")
}


kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.fromTarget("17"))
    }
}
 

dependencies {


    implementation(libs.android.material)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.drawerlayout)
    testImplementation(libs.junit)
    // Real org.json for JVM unit tests (Android's copy is a stub outside a device).
    testImplementation("org.json:json:20240303")
}
