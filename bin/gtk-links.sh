#!/usr/bin/env bash
# Follows links to the GTK gallery the way a desktop does: by starting it with the link, while it runs and while it
# does not. Run by bin/gtk-selftests.sh, with the binary; needs a display and dbus-run-session.
set -euo pipefail
bin=$1
log=$2
# A session bus of its own: GApplication finds the running copy through it, and must not find the user's. One that
# starts no services, because the desktop's portal, started on it, keeps GTK waiting 25 s for a keyring.
if [ -z "${THICKET_LINKS_BUS:-}" ]; then
  conf=$(mktemp)
  cat >"$conf" <<'XML'
<!DOCTYPE busconfig PUBLIC "-//freedesktop//DTD D-Bus Bus Configuration 1.0//EN"
 "http://www.freedesktop.org/standards/dbus/1.0/busconfig.dtd">
<busconfig>
  <type>session</type>
  <listen>unix:tmpdir=/tmp</listen>
  <policy context="default">
    <allow send_destination="*" eavesdrop="true"/>
    <allow eavesdrop="true"/>
    <allow own="*"/>
  </policy>
</busconfig>
XML
  status=0
  THICKET_LINKS_BUS=1 dbus-run-session --config-file="$conf" -- "$0" "$@" || status=$?
  rm -f "$conf"
  exit $status
fi

# That bus has no accessibility service either, which GTK would warn about.
export GTK_A11Y=none
THICKET_GALLERY_LINKS=1 timeout 60 "$bin" thicketgallery://book/7 >"$log" 2>&1 &
first=$!
wait_for() { # line
  for _ in $(seq 1 50); do grep -qxF "[links] $1" "$log" && return 0; sleep 0.1; done
  return 1
}
status=0
says() { # what, command...
  local what=$1; shift
  if "$@"; then echo "   ok: $what"; else echo "   FAIL: $what"; status=1; fi
}
says "started with a link, it opens that screen over its first" wait_for "Book(7) < Catalogue"
says "a second start hands its link over and ends" timeout 10 "$bin" thicketgallery://sections
says "and the running one opens it on top" wait_for "Sections < Book(7) < Catalogue"
says "a link it does not know" timeout 10 "$bin" thicketgallery://nowhere
says "a start without a link" timeout 10 "$bin"
wait $first || { echo "   FAIL: the gallery ended with an error"; status=1; }
says "neither changed anything" [ "$(grep -c '^\[links\]' "$log")" = 2 ]
says "and GTK had nothing to complain about" eval '! grep -E "CRITICAL|WARNING" "$log"'
exit $status
