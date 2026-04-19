import io.izzel.taboolib.gradle.Basic
import io.izzel.taboolib.gradle.Bukkit
import io.izzel.taboolib.gradle.BukkitHook
import io.izzel.taboolib.gradle.MinecraftChat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    `java-library`
    kotlin("jvm") version "2.0.21"
    id("io.izzel.taboolib") version "2.0.30"
}

taboolib {
    env {
        // 启用 Bukkit 平台（含基础工具：命令、配置、调度等）
        install(Basic,Bukkit, MinecraftChat)
    }
    description {
        name(rootProject.name)
        contributors {
            name("you")
        }
    }
    version { taboolib = "6.2.4-6b473c4" }
}

repositories {
    mavenLocal()
    mavenCentral()
}

dependencies {
    compileOnly(kotlin("stdlib"))
    compileOnly("ink.ptms.core:v11200:11200")
}

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
}

tasks.withType<KotlinCompile> {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_1_8)
        freeCompilerArgs = listOf("-Xjvm-default=all")
    }
}
