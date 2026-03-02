plugins {
    kotlin("multiplatform")
    id("com.android.library")
    id("com.apollographql.apollo") version "4.3.3"
}

kotlin {
    androidTarget()
    iosX64()
    iosArm64()
    iosSimulatorArm64()
    jvm()
    js(IR) {
        browser()
    }

    sourceSets {
        commonMain.dependencies {
            api(libs.apollo.runtime)
            api(libs.apollo.normalized.cache)
        }
    }
}

apollo {
    service("service") {
        packageName.set("com.finance.graphql")
        introspection {
            endpointUrl.set("http://localhost:3000/graphql")
            schemaFile.set(file("src/commonMain/graphql/schema.graphqls"))
        }
    }
}

android {
    namespace = "com.finance.graphql"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
    }
}