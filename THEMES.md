# PocketCode 0.1.0 主题

在「设置 → 主题风格」点一种主色即可保存。首次使用和未知的主色标识都采用藏青墨。日间保留暖纸底色，夜间保留暖炭底色。主色与跟随系统、日间、夜间的设置分别保存。使用自定义 JSON 时，点击内置色板会切回跟随系统。

| 主色 | 日间主色 | 日间浅强调底 | 夜间主色 | 夜间浅强调底 |
| --- | --- | --- | --- | --- |
| 藏青墨 | `#28508C` | `#EDF2F9` | `#82B1F2` | `#222B3A` |
| 松烟青黛 | `#1E665E` | `#EAF4F2` | `#6EC8BC` | `#1F302E` |
| 暮色紫藤 | `#5F468F` | `#F1EEF8` | `#B8A2E8` | `#2A2438` |
| 朱砂红陶 | `#B53D24` | `#FBEFEB` | `#F0937B` | `#362420` |

## 自定义 JSON

想调整配色、卡片圆角和留白，只需导入一个本地 JSON 文件。想改变主题的选择逻辑，可以在源码中实现 [ThemeProvider](app/src/main/java/dev/spike/codex/ThemeProvider.java)。

## 直接试用

1. 解压源码包，从 themes 目录选择 [松绿浅色](themes/pine.json) 或 [鸢尾深色](themes/iris.json)。
2. 打开「设置 → 主题风格 → 导入本地皮肤」，在系统文件选择器中点选 JSON。
3. 界面会重建。检查对话、输入框、设置卡片和项目预览。要恢复默认外观，选择「藏青墨」与「跟随系统」。也可固定为夜间暖炭或日间温润纸感。

应用将有效配置保存在本机设置中。修改原文件后需要重新导入。导入失败会提示并恢复跟随系统。启动时遇到不能解析的配置，也会按系统深浅色使用内置方案。

## 纸感色板

内置主题的背景、卡片与次级表面依次为日间 `#F7F5F0`、`#FFFFFF`、`#EFECE5`，夜间 `#1B1917`、`#24211E`、`#2D2925`。暖色线条的不透明度分别为 11% 和 13%。卡片、输入舱、抽屉顶部与按钮的默认圆角分别为 16、22、26 和 10 dp。

色样与装饰保留原色。文字和主要按钮使用 `ThemeTokens.ink()`，在需要时向正文色靠近，保证对比度达到 5.0。`minContrast()` 覆盖六种实际文字颜色与五种表面的全部组合。自定义颜色仍需符合原有的对比度要求。

## 编辑一份皮肤

以下示例固定使用浅色底板，保留默认文字，更换强调色并稍微增大卡片圆角。可直接保存为 UTF-8 的 JSON 文件。

~~~json
{
  "base": "light",
  "accent": "#135043",
  "accentSurface": "#DFF3EB",
  "radius": 22,
  "spacing": 9
}
~~~

文件上限 8192 字节。使用一个非空、单层的对象。键名区分大小写。同一个键只能出现一次。颜色使用不透明的 `#RRGGBB`，数值写整数。注释、尾逗号、浮点数、嵌套对象、透明色或未知键都会导致回退。

| 字段 | 具体作用 | 参数 |
| --- | --- | --- |
| base | 其余默认值和系统栏图标明暗 | `light` 或 `dark`，省略时按系统选择 |
| background、surface、field | 页面、卡片、输入区域 | 六位颜色 |
| outline | 分隔线和轮廓 | 六位颜色 |
| text、muted | 正文、辅助说明 | 六位颜色 |
| accent、accentSurface | 主要操作及其浅底或深底 | 六位颜色 |
| danger、warning | 危险操作与提醒 | 六位颜色 |
| link、linkSurface | 链接和链接背景 | 六位颜色 |
| radius | 卡片圆角，其他圆角由它推导 | 8 至 28，默认 16，单位 dp |
| spacing | 基础间距，边距和各级留白由它推导 | 6 至 10，默认 8，单位 dp |

如果省略 `base`，请在两种系统配色下分别检查。适合浅色的深文字，放到深色底板上可能触发回退。只想调整形状时，`{"radius":16,"spacing":8}` 可以随系统变色。

## 可读性和预览

[ThemeTokens](app/src/main/java/dev/spike/codex/ThemeTokens.java) 使用 sRGB 相对亮度计算 (L亮 + 0.05) / (L暗 + 0.05)。六种文字色分别与五种背景色配对，共 30 组，最低要求 5.0∶1。另校验黑色或白色系统图标在各背景上的对比度。遇到回退时，先只改圆角，再一次改一对颜色。1.7.2 的八组实测中，日间最低为 5.003398，夜间最低为 5.127084。

[SystemBars](app/src/main/java/dev/spike/codex/SystemBars.java) 控制透明系统栏和图标亮度。预览标题和底板使用当前主题，网页自身的 CSS 与图片内容保留。图标、启动页等编译资源在 [res](app/src/main/res/) 中维护。皮肤不能注入脚本、网络地址、资源路径或任意类。

## 源码扩展

在 `dev.spike.codex` 包建立 `PocketApplication.java`，在 [AndroidManifest.xml](app/src/main/AndroidManifest.xml) 已有的 application 上加 `android:name=".PocketApplication"`。如果已有 Application，可直接在它的 onCreate 中注册。下面只为跟随系统时的深色模式提供额外配色，用户手动选择的模式继续使用内置逻辑。

~~~java
package dev.spike.codex;

public final class PocketApplication extends android.app.Application {
    @Override public void onCreate() {
        super.onCreate();
        ThemeTokens.install((systemDark, mode, skinJson) -> {
            if (!systemDark || !"system".equals(mode)) return null;
            return ThemeTokens.parse(
                "{\"base\":\"dark\",\"accent\":\"#CEBEFF\",\"radius\":14}", true);
        });
    }
}
~~~

注册发生在 MainActivity 选取主题之前。`provide` 收到系统深浅色、`system / dark / light / custom` 之一及保存的 JSON。返回 null 可交给内置逻辑处理，抛出 RuntimeException 则回退到系统主题。不要在提供者内部再调用 `resolve`，以免递归。`ThemeTokens.install(null)` 可撤销注册，下一次选取主题时生效。

[发布裁剪配置](tools/proguard-080.pro) 保留 ThemeProvider 与 ThemeTokens 的公开接口。新增 Application 后，需一并保留由系统按名称创建的入口，例如以下规则，并重新构建和检查启动流程。

~~~pro
-keep,allowoptimization class dev.spike.codex.PocketApplication { public <init>(); }
~~~

使用 [Smoke080](tests/Smoke080.java) 检查语法、对比度和回退，使用 [ThemeTest](tests/view074/ThemeTest.java) 检查界面和持久化。运行 `bash tools/check-source.sh` 可查看示例的对比度。
