#!/bin/sh
set -eu
ios_dir=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
xcrun swiftc -module-cache-path "$scratch/cache" -o "$scratch/core-checks" \
    "$ios_dir/ios/Models.swift" "$ios_dir/ios/LocalDatabase.swift" "$ios_dir/ios/API.swift" \
    "$ios_dir/ios/SharedScheduleStore.swift" "$ios_dir/ios/SharedCalendarEvent.swift" "$ios_dir/ios/AccountRepository.swift" \
    "$ios_dir/Tests/CoreChecks.swift" "$ios_dir/Tests/SharedScheduleChecks.swift"
"$scratch/core-checks"
