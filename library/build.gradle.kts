plugins {
    alias(libs.plugins.android.library)
    id("maven-publish")
}

android {
    namespace = "com.jack.safewebview"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
        consumerProguardFiles("consumer-rules.pro")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = false
    }
}

dependencies {
    api(libs.androidx.webkit)
    api(libs.androidx.lifecycle.common)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.lifecycle.runtime.ktx)

    testImplementation(libs.junit)
}

afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                groupId = findProperty("GROUP")?.toString() ?: "com.jack.safewebview"
                artifactId = findProperty("POM_ARTIFACT_ID")?.toString() ?: "safewebview"
                version = findProperty("VERSION_NAME")?.toString() ?: "2.0.0"

                pom {
                    name.set(findProperty("POM_NAME")?.toString() ?: "SafeWebView")
                    description.set(
                        findProperty("POM_DESCRIPTION")?.toString()
                            ?: "Enterprise-grade secure and high-performance Android WebView container"
                    )
                    url.set(findProperty("POM_URL")?.toString() ?: "")
                    licenses {
                        license {
                            name.set(
                                findProperty("POM_LICENCE_NAME")?.toString()
                                    ?: "The Apache Software License, Version 2.0"
                            )
                            url.set(
                                findProperty("POM_LICENCE_URL")?.toString()
                                    ?: "https://www.apache.org/licenses/LICENSE-2.0.txt"
                            )
                        }
                    }
                    developers {
                        developer {
                            id.set(findProperty("POM_DEVELOPER_ID")?.toString() ?: "jack")
                            name.set(findProperty("POM_DEVELOPER_NAME")?.toString() ?: "Jack")
                            email.set(
                                findProperty("POM_DEVELOPER_EMAIL")?.toString()
                                    ?: "xuningjack@126.com"
                            )
                        }
                    }
                    scm {
                        url.set(findProperty("POM_SCM_URL")?.toString() ?: "")
                        connection.set(findProperty("POM_SCM_CONNECTION")?.toString() ?: "")
                        developerConnection.set(
                            findProperty("POM_SCM_DEV_CONNECTION")?.toString() ?: ""
                        )
                    }
                }
            }
        }
    }
}
