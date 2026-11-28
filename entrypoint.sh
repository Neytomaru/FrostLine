#!/bin/sh
set -eu

mkdir -p /data/plugins
for plugin in /opt/frostline/plugins/*.jar; do
    [ -f "$plugin" ] || continue
    target="/data/plugins/$(basename "$plugin")"
    if [ ! -f "$target" ] || ! cmp -s "$plugin" "$target"; then
        temporary="$target.frostline-new"
        cp "$plugin" "$temporary"
        mv -f "$temporary" "$target"
    fi
done

exec /start "$@"
