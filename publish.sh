#!/usr/bin/env bash
# 发布到 GitHub
# 用法： GH_USER=你的用户名 GH_TOKEN=你的PAT ./publish.sh
set -euo pipefail

: "${GH_USER:?需要 GH_USER=你的 GitHub 用户名}"
: "${GH_TOKEN:?需要 GH_TOKEN=你的 Personal Access Token（scope: repo）}"
REPO="${REPO:-pickpage}"
VER="${VER:-2.2}"

echo "==> 提交本地改动"
git add -A
git -c user.email="$GH_USER@users.noreply.github.com" -c user.name="$GH_USER" \
    commit -qm "PickPage $VER" || echo "（没有新改动）"
git branch -M main

echo "==> 创建仓库 $GH_USER/$REPO"
curl -s -o /dev/null -w "%{http_code}\n" \
  -H "Authorization: token $GH_TOKEN" \
  -H "Accept: application/vnd.github+json" \
  https://api.github.com/user/repos \
  -d "{\"name\":\"$REPO\",\"description\":\"Android 抓取与下载工具箱：网页点选、多线程下载、媒体嗅探、B站/抖音/YouTube\",\"homepage\":\"https://github.com/$GH_USER/$REPO\"}" || true

echo "==> 推送"
git remote remove origin 2>/dev/null || true
git remote add origin "https://$GH_USER:$GH_TOKEN@github.com/$GH_USER/$REPO.git"
git push -u origin main

echo "==> 发 Release"
UPLOAD=$(curl -s -X POST \
  -H "Authorization: token $GH_TOKEN" -H "Accept: application/vnd.github+json" \
  "https://api.github.com/repos/$GH_USER/$REPO/releases" \
  -d "{\"tag_name\":\"v$VER\",\"name\":\"拾页 $VER\",\"body\":\"抓取 / 下载 / 嗅探 / B站 / 抖音 / YouTube 助手\"}" \
  | python3 -c "import sys,json;print(json.load(sys.stdin).get('upload_url','').split('{')[0])")

if [ -n "$UPLOAD" ]; then
  curl -s -X POST -H "Authorization: token $GH_TOKEN" \
    -H "Content-Type: application/vnd.android.package-archive" \
    --data-binary @"pickpage.apk" \
    "$UPLOAD?name=pickpage-$VER.apk" | head -c 200
  echo
fi

# 清掉带 token 的 remote
git remote set-url origin "https://github.com/$GH_USER/$REPO.git"
echo "完成：https://github.com/$GH_USER/$REPO"
