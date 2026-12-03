#!/usr/bin/env bash
# Yeni sürüm yayınlar: sürüm numarasını artırır, commit'ler, etiketler, CI'ın APK'yı derlemesini bekler,
# sonra sürümü "ön sürüm (debug)" olarak işaretleyip sürüm notunu yazar.
#
# Kullanım (depo klasöründen):
#   bash tools/release.sh "Sürüm notu"            # son etiketin yama numarasını artırır (1.6.0 -> 1.6.1)
#   bash tools/release.sh "Sürüm notu" 1.7.0      # sürümü kendiniz belirleyin
set -euo pipefail
cd "$(dirname "$0")/.."

NOTES="${1:-Hata düzeltmeleri ve iyileştirmeler.}"
GRADLE=app/build.gradle.kts

# Sürümü dosyadan değil son etiketten okuruz: zip kopyalanıp dosya üzerine yazılsa bile sayaç bozulmaz.
git fetch --tags --quiet origin || true
last="$(git tag --list 'v[0-9]*' --sort=-v:refname | head -n1)"
last="${last#v}"
: "${last:=0.0.0}"

if [ -n "${2:-}" ]; then
  new="${2#v}"
else
  IFS=. read -r MA MI PA <<<"${last%%-*}"
  new="${MA:-0}.${MI:-0}.$(( ${PA:-0} + 1 ))"
fi
if git rev-parse -q --verify "refs/tags/v$new" >/dev/null; then
  echo "v$new etiketi zaten var." >&2; exit 1
fi
IFS=. read -r a b c <<<"${new%%-*}"
code=$(( ${a:-0} * 10000 + ${b:-0} * 100 + ${c:-0} ))    # her zaman artan: 1.6.1 -> 10601

echo "Son sürüm: v$last  ->  Yeni sürüm: v$new  (versionCode $code)"
sed -i "s/versionName = \"[^\"]*\"/versionName = \"$new\"/; s/versionCode = [0-9]*/versionCode = $code/" "$GRADLE"
grep -q "versionName = \"$new\"" "$GRADLE" || { echo "Sürüm $GRADLE içinde güncellenemedi." >&2; exit 1; }

git add -A
git diff --cached --quiet || git commit -q -m "Sürüm $new: $NOTES"
git pull --rebase --quiet origin main
git push --quiet origin main
git tag "v$new"
git push --quiet origin "v$new"
echo "Etiket gönderildi, CI derlemesi başlıyor…"

# Etiketin tetiklediği çalışmayı bul ve bitmesini bekle
run=""
for _ in $(seq 1 30); do
  run="$(gh run list --workflow=android.yml --branch "v$new" --limit 1 --json databaseId --jq '.[0].databaseId' 2>/dev/null || true)"
  [ -n "$run" ] && break
  sleep 4
done
[ -n "$run" ] || run="$(gh run list --workflow=android.yml --limit 1 --json databaseId --jq '.[0].databaseId')"
if ! gh run watch "$run" --exit-status; then
  # Başarısız derlemede etiketi geri al: düzeltip tekrar çalıştırınca aynı sürüm numarası kullanılır (atlanmaz).
  git push --quiet origin ":refs/tags/v$new" || true
  git tag -d "v$new" >/dev/null || true
  echo "Derleme başarısız; v$new etiketi geri alındı. Ayrıntı: gh run view $run --log-failed" >&2
  exit 1
fi

gh release edit "v$new" --prerelease --title "Flasher Builder $new (debug)" --notes "$NOTES"
echo "Yayınlandı: $(gh release view "v$new" --json url --jq .url)"
