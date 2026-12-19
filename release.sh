#!/usr/bin/env bash
# ./release.sh "<release notes>": bump the version, build, publish the in-app update. VERSION=x.y.z sets the name.
set -euo pipefail
cd "$(dirname "$0")"
V=vercel-update/version.json
[ -s vercel-update/address.txt ] || { echo "The update site is not set up (vercel-update/address.txt is empty)."; exit 1; }
[ -d vercel-update/.vercel ] || { echo "vercel-update is not linked to a Vercel project."; exit 1; }
cp "$V" "$V.bak"; trap 'mv "$V.bak" "$V"; echo "Release failed: version put back."' ERR
ruby -rjson -e 'd=JSON.parse(File.read(ARGV[0])); d["versionCode"]+=1; p=d["versionName"].split(".").map(&:to_i); p[2]+=1; d["versionName"]=ENV["VERSION"]||p.join("."); d["notes"]=ARGV[1]; File.write(ARGV[0], JSON.pretty_generate(d)+"\n")' "$V" "${1:-Improvements and fixes}"
./build-apk.sh
cp PulsePlayer.apk vercel-update/PulsePlayer.apk
ruby -rjson -rdigest -e 'd=JSON.parse(File.read(ARGV[0])); d["sha256"]=Digest::SHA256.file(ARGV[1]).hexdigest; File.write(ARGV[0], JSON.pretty_generate(d)+"\n")' "$V" PulsePlayer.apk
(cd vercel-update && vercel --prod --yes)
trap - ERR; rm "$V.bak"
echo "Released $(ruby -rjson -e 'print JSON.parse(File.read(ARGV[0]))["versionName"]' "$V")"
