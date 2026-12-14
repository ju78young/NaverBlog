#!/bin/sh
# Xvfb 환경에서 임의의 파이썬 스크립트를 돌린다 (개발 확인용)
APTW=/workspace/.aptwork
XKB=/workspace/work/_tk/root/usr/share/X11/xkb
mkdir -p /tmp/xb /tmp/.X11-unix
cp "$APTW/xbin/xkbcomp" /tmp/xb/xkbcomp 2>/dev/null
chmod +x /tmp/xb/xkbcomp 2>/dev/null
export LD_LIBRARY_PATH=/workspace/work/_tk/root/usr/lib/x86_64-linux-gnu:$APTW/root/usr/lib/x86_64-linux-gnu:/workspace/.pwlibs/root/usr/lib/x86_64-linux-gnu
export TCL_LIBRARY=/workspace/work/_tk/root/usr/share/tcltk/tcl8.6
export TK_LIBRARY=/workspace/work/_tk/root/usr/share/tcltk/tk8.6
export DISPLAY=:99
"$APTW/xbin/Xvfb_patched" :99 -screen 0 1400x1100x24 -xkbdir "$XKB" -nolisten tcp >/tmp/xvfb.log 2>&1 &
sleep 2.5
cd /workspace/work/naver-blog-pc-helper
python3 "$@"
RC=$?
exit $RC
