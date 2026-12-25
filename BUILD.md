# Build notes · 构建说明

## English

The 1.0.0 source release requires Java 21, a local copy of the Superb Warfare JAR, and the local aircraft resource tree. That tree includes models, textures, and sound effects and is excluded from Git. The build also needs the local logo and the aircraft item textures referenced under `src/main/resources`. See [ASSETS.md](ASSETS.md) for asset provenance.

With those inputs in place, run the Gradle wrapper. The local build writes `build/libs/Block Thunder-1.0.0.jar`.

```powershell
.\gradlew.bat build "-PsuperbWarfareJar=C:/path/to/superbwarfare.jar"
```

## 简体中文

构建 1.0.0 需要 Java 21、本地卓越前线 JAR 和完整的本地飞机素材目录。模型、贴图和音效留在 `local-assets/`。本地模组图标及飞机物品贴图位于 `src/main/resources/`，也未随源码分发。素材来源见 [ASSETS.md](ASSETS.md)。

准备好素材后，运行上面的 Gradle 命令即可生成 `build/libs/Block Thunder-1.0.0.jar`。
