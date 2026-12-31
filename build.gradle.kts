plugins {
    java
    alias(libs.plugins.shadow)
}

group = "me.ddggdd135.slimeae"
version = project.property("version").toString()

java {
    // 与 CI、JitPack 和 NetworksExpansion 的编译依赖保持一致。
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://jitpack.io")
    maven("https://repo.alessiodp.com/releases/")
    maven("https://hub.spigotmc.org/nexus/content/repositories/snapshots/")
    maven("https://oss.sonatype.org/content/groups/public/")
    maven("https://repo.codemc.org/repository/maven-public/")
}

dependencies {
    // Core
    compileOnly(libs.paper.api)
    compileOnly(libs.slimefun4)
    compileOnly(libs.guizhan.lib.plugin)
    compileOnly(libs.pinyin)
    compileOnly(libs.sqlite.jdbc)

    // Tools etc.（打包进 jar）
    implementation(libs.bstats)
    implementation(libs.hikaricp)
    implementation(libs.libby.bukkit)
    // 原由 GuguSlimefunLib shade 内嵌的 Item-NBT-API，现由本插件直接内嵌并 relocate
    implementation(libs.item.nbt.api)

    // Supported Plugins
    compileOnly(libs.infinity.expansion)
    compileOnly(libs.just.enough.guide)
    // System-scoped local JARs（蓬松/网络拓展/末地科技/星系/黑曜石/异域花园/逻辑/乱序）
    compileOnly(fileTree(mapOf("dir" to "lib", "include" to listOf("*.jar"))))

    testImplementation(platform("org.junit:junit-bom:5.10.2"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation(libs.mockito.core)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

configurations {
    // 单测引用了 compileOnly 的 Slimefun/GuguLib 类型，需让测试 classpath 继承 compileOnly
    testCompileClasspath { extendsFrom(configurations.compileOnly.get()) }
    testRuntimeClasspath { extendsFrom(configurations.compileOnly.get()) }
}

tasks.test {
    useJUnitPlatform()
}

tasks.withType<JavaExec>().configureEach {
    systemProperty("file.encoding", "UTF-8")
    systemProperty("sun.stdout.encoding", "UTF-8")
    systemProperty("sun.stderr.encoding", "UTF-8")
}

tasks.withType<JavaCompile>().configureEach {
    // Gradle 守护进程可能沿用系统编码，主代码和测试都按 UTF-8 编译。
    options.encoding = "UTF-8"
    options.release = 21
}

tasks {
    compileJava {
        options.compilerArgs.add("-Xlint:-removal")
    }

    processResources {
        filteringCharset = "UTF-8"
        filesMatching("plugin.yml") {
            expand("version" to project.version.toString())
        }
    }

    shadowJar {
        archiveBaseName.set("SlimeAE")
        archiveVersion.set(project.version.toString())
        archiveClassifier.set("")

        minimize()

        // Relocations
        relocate("org.bstats", "me.ddggdd135.slimeae.libs.bstats")
        relocate("com.zaxxer.hikari", "me.ddggdd135.slimeae.libs.hikari")
        relocate("net.byteflux.libby", "me.ddggdd135.slimeae.libs.libby")
        relocate("de.tr7zw.changeme.nbtapi", "me.ddggdd135.slimeae.libs.nbtapi")

        // NBT-API 内部存在反射/动态加载的 NBT 类型，避免 minimize 裁掉未静态引用的类
        minimize {
            exclude(dependency("com.github.TimetownDev:Item-NBT-API:.*"))
            exclude(dependency("com.github.TimetownDev.Item-NBT-API:.*:.*"))
        }

        exclude("META-INF/*")

        duplicatesStrategy = DuplicatesStrategy.EXCLUDE
        mergeServiceFiles()
    }

    build {
        dependsOn(shadowJar)
    }
}

// Set default tasks
defaultTasks("clean", "build")
