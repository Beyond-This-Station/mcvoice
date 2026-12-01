# `atshim` — 受限环境下的构建补丁（可选）

**正常人不需要看这个目录。** 只有当你编译时遇到下面这种错误时才用得上：

```
Exception in thread "main" java.nio.file.ReadOnlyFileSystemException
    at jdk.zipfs/jdk.nio.zipfs.ZipFileSystem.checkWritable(ZipFileSystem.java:373)
    at net.minecraftforge.accesstransformer.TransformerProcessor.lambda$processJar$3(...)
```

## 原因

ForgeGradle 的「访问转换器」这一步是用 `java.nio.file` 的 **zipfs** 把 Minecraft/Forge 的 jar
重写一遍（只改访问修饰符）。zipfs 在打开 jar 前会调用 `Files.isWritable()`，而某些受限环境
（受限令牌 / 低完整性级别 / 奇怪的安全软件）会让 `Files.isWritable()` **恒返回 false**，
于是 zipfs 退化成只读，写入就抛 `ReadOnlyFileSystemException`。

用 JDK 自带 API 验证：

```java
Files.writeString(newFile, "x");     // OK
Files.isWritable(newFile);           // false  ← 元凶
FileSystems.newFileSystem(newFile, Map.of("create", "true")); // ReadOnlyFileSystemException
```

## 补丁

用一个只做「流式复制」的等价实现替换那一步的工具类。访问转换器只放宽访问修饰符，
如果你的模组没有依赖 Forge 的 AT 成员（本模组就没有），复制出来的 jar 完全等价。

```bash
# 1. 编译替换类
javac -d out tools/atshim/net/minecraftforge/accesstransformer/TransformerProcessor.java

# 2. 把它塞进 Gradle 缓存里的 accesstransformers fatjar（建议先备份）
#    路径形如:
#    <GRADLE_USER_HOME>/caches/forge_gradle/maven_downloader/net/minecraftforge/
#        accesstransformers/<ver>/accesstransformers-<ver>-fatjar.jar
#    删掉 net/minecraftforge/accesstransformer/TransformerProcessor*.class，
#    加入 out/net/minecraftforge/accesstransformer/TransformerProcessor.class
```

PowerShell 版（直接把 jar 打开 Update 模式改）：

```powershell
Add-Type -AssemblyName System.IO.Compression.FileSystem
$jar = "…\accesstransformers-8.2.14-fatjar.jar"
$zip = [System.IO.Compression.ZipFile]::Open($jar, 'Update')
$zip.Entries | Where-Object { $_.FullName -like "net/minecraftforge/accesstransformer/TransformerProcessor*" } |
    ForEach-Object { $_.Delete() }
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
    $zip, "out\net\minecraftforge\accesstransformer\TransformerProcessor.class",
    "net/minecraftforge/accesstransformer/TransformerProcessor.class") | Out-Null
$zip.Dispose()
```

改完之后 Gradle 会认为缓存里的文件坏了，可能重新下载覆盖你的补丁——那就把
`accesstransformers-*.jar.md5` 一起更新成新文件的 MD5。
