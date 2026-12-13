# 发布步骤

## 1. 构建

```bash
./build.sh
```

产物 `pickpage.apk`，版本号在 `AndroidManifest.xml` 的 `versionCode` / `versionName`。

## 2. 建仓库并推送

```bash
git init
git add .
git commit -m "PickPage 2.0"
git branch -M main
git remote add origin https://github.com/<你的用户名>/pickpage.git
git push -u origin main
```

## 3. 发 Release

网页上：仓库 → Releases → Draft a new release

- Tag：`v2.1`
- 标题：`拾页 2.2`
- 附件：拖入 `pickpage.apk`，重命名为 `pickpage-2.0.apk`

或用 gh：

```bash
gh release create v2.0 pickpage.apk#pickpage-2.0.apk --title "拾页 2.2" --notes "抓取、下载、B 站、抖音、YouTube 助手"
```

## 4. 注意

- `release.keystore` 与 `build/` 已在 `.gitignore` 里，不要提交
- 换版本号后覆盖安装不会丢数据；换签名则必须先卸载
