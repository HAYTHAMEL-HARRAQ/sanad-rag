#!/usr/bin/env bash
# Rebuilds the sample corpus from the original public repositories (pinned commits).
# Three documents are official PDFs, copied unchanged. The other three are published as Markdown,
# so they are converted to PDF here with pandoc and LibreOffice; the wording is not changed.
# Needs: git, pandoc, libreoffice. The resulting PDFs are already in corpus/pdf/.
set -euo pipefail
cd "$(dirname "$0")/.."
out="$PWD/corpus/pdf"; work="$(mktemp -d)"
mkdir -p "$out"

fetch() { # repo commit dir
  git init -q "$work/$3"
  git -C "$work/$3" fetch -q --depth 1 "https://github.com/$1" "$2"
  GIT_LFS_SKIP_SMUDGE=1 git -C "$work/$3" checkout -q FETCH_HEAD
}

to_pdf() { # name title lang files...
  local name="$1" title="$2" lang="$3"; shift 3
  printf '# %s\n\n' "$title" > "$work/$name.md"
  # Website front matter: keep the title, drop the rest.
  for f in "$@"; do
    awk 'NR == 1 && /^---/ { skip = 1; next }
         skip && /^---/ { skip = 0; next }
         skip && /^title:/ { sub(/^title: */, "# "); print; next }
         !skip' "$f"
    printf '\n\n'
  done >> "$work/$name.md"
  # Images are dropped: the assistant only reads text.
  sed -E -i 's/!\[[^]]*\]\([^)]*\)//g' "$work/$name.md"
  pandoc -f gfm -t docx --metadata lang="$lang" -o "$work/$name.docx" "$work/$name.md"
  soffice --headless --convert-to pdf --outdir "$out" "$work/$name.docx" >/dev/null 2>&1
}

fetch clef/handbook a9a576eb7362d76a5435de69b83bdb650bd86e90 clef
fetch LINCnil/Guide-RGPD-du-developpeur c132de41486e54fc5da056ace55a9b9c8d1b68c4 cnil
fetch DISIC/politique-de-contribution-open-source cf21e4cea2b28e259ba7503b5cdb9c614c6ccde3 disic
fetch OWASP/ASVS 55c2dab2cbfc9b80c8e838c114febf3b9dea733d asvs
fetch OWASP/API-Security 33cea37b2ffde3e2e62f6b5d79a029a22a846633 api
fetch OWASP/Top10 3a31f35346c3f4e90f350395124382fa53af2afe top10

c="$work/clef"
to_pdf clef-employee-handbook "Clef Employee Handbook" en \
  "$c/Mission Statement.md" "$c/Clef Values.md" \
  "$c/Benefits and Perks/"*.md "$c/Employment Policies/"*.md \
  "$c/Operations Documents/"*.md "$c/Onboarding Documents/"*.md
to_pdf cnil-guide-rgpd-developpement "Guide RGPD de l'équipe de développement" fr "$work/cnil/"[0-9][0-9]*.md
d="$work/disic"
to_pdf politique-contribution-open-source "Politique de contribution aux logiciels libres de l'État" fr \
  "$d/introduction.md" "$d/ouverture.md" "$d/pratique.md" "$d/gouvernance.md" "$d/instanciation.md" "$d/faq.md"

cp "$work/asvs/4.0/OWASP Application Security Verification Standard 4.0.3-ar.pdf" "$out/owasp-asvs-4.0.3-ar.pdf"
cp "$work/api/editions/2019/ar/dist/owasp-api-security-top-10-ar.pdf" "$out/owasp-api-security-top-10-2019-ar.pdf"
cp "$work/top10/2017/OWASP Top 10-2017 (en).pdf" "$out/owasp-top-10-2017-en.pdf"
rm -rf "$work"
ls -la "$out"
