# The three calls to R2 that backup.sh and restore.sh need. Source it with R2_ENDPOINT, R2_BUCKET, R2_ACCESS_KEY_ID and
# R2_SECRET_ACCESS_KEY set. The keys go to curl through a pipe, so they never show in the list of processes.

: "${R2_ENDPOINT:?}" "${R2_BUCKET:?}" "${R2_ACCESS_KEY_ID:?}" "${R2_SECRET_ACCESS_KEY:?}"

r2() { # r2 <path after the bucket> [more curl options]
  local path=$1; shift
  curl -sS --fail --retry 4 --retry-all-errors --retry-delay 10 --connect-timeout 20 --max-time 900 \
    --aws-sigv4 'aws:amz:auto:s3' -K <(printf 'user = "%s:%s"\n' "$R2_ACCESS_KEY_ID" "$R2_SECRET_ACCESS_KEY") \
    "$@" "${R2_ENDPOINT%/}/$R2_BUCKET$path"
}
r2_put() { r2 "/$2" --upload-file "$1" -o /dev/null; }
r2_get() { r2 "/$1" -o "$2"; }
r2_list() { # every key under a prefix, oldest first (the names start with the time); at most 1,000, and says so when there are more
  local xml; xml=$(r2 "?list-type=2&prefix=${1//\//%2F}") || return
  case $xml in *'<IsTruncated>true'*) echo "more than 1,000 files under $1" >&2; return 1;; esac
  printf '%s' "$xml" | grep -o '<Key>[^<]*</Key>' | sed 's/<[^>]*>//g' | sort || true
}
