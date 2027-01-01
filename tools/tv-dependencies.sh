#!/usr/bin/env bash
# Pinned equivalents of the controller's Gradle dependencies for direct SDK builds.
# Source this file in a bash shell. Pre-fill REMOTE_TV_DEPS_DIR for offline builds.
tv_jars=()
tv_dep_dir=${REMOTE_TV_DEPS_DIR:-$HOME/.cache/ultimate-remote/tv}
mkdir -p "$tv_dep_dir"
while read -r hash path; do
    dependency="$tv_dep_dir/${path##*/}"
    if [[ ! -s "$dependency" ]]; then
        download=$(mktemp "$tv_dep_dir/download.XXXXXX")
        if ! curl -fsSL --retry 2 "https://repo.maven.apache.org/maven2/$path" -o "$download" ||
           ! echo "$hash  $download" | sha256sum --check --quiet; then
            rm -f "$download"
            exit 1
        fi
        mv "$download" "$dependency"
    fi
    echo "$hash  $dependency" | sha256sum --check --quiet
    tv_jars+=("$dependency")
done <<'JARS'
4ad9ff6bb4d6910488a71b08d2a02545852ac327c37a38844f525f9e0332b6d5 org/java-websocket/Java-WebSocket/1.6.1/Java-WebSocket-1.6.1.jar
7b751d952061954d5abfed7181c1f645d336091b679891591d63329c622eb832 org/slf4j/slf4j-api/2.0.17/slf4j-api-2.0.17.jar
3716f83649ec66161a2edefd4f49df34d1dd1c51cdcf941996c6987260f0a829 org/slf4j/slf4j-nop/2.0.17/slf4j-nop-2.0.17.jar
JARS
