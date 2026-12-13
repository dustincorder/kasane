# Extract a single published section without falling back to Unreleased.
/^## / {
    if (selected) exit
    selected = version != "" && version != "Unreleased" && $0 == "## " version
    next
}
selected {
    if ($0 ~ /[^[:space:]]/) content = 1
    if (content) print
}
END {
    if (!content) {
        print "Missing or empty changelog section: " version > "/dev/stderr"
        exit 1
    }
}
