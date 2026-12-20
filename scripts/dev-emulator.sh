#!/usr/bin/env bash
set -euo pipefail
sdk=${ANDROID_HOME:?Set ANDROID_HOME}
export PATH="$sdk/cmdline-tools/latest/bin:$sdk/platform-tools:$sdk/emulator:$PATH"
home=${ANDROID_AVD_HOME:-${ANDROID_USER_HOME:-$HOME/.android}/avd}
if [[ ! -e $home/KasaneDev.ini ]]; then
    avdmanager create avd -n KasaneDev -k 'system-images;android-34;default;x86_64' -d pixel_2
    config=$home/KasaneDev.avd/config.ini
    sed -i -E '/^(hw\.(cpu.ncore|ramSize|lcd\.(width|height|density)|camera\.(back|front)|gpu\.(enabled|mode))|skin\.(name|path)|showDeviceFrame|disk.dataPartition.size) *=/d' "$config"
    cat >>"$config" <<'CONFIG'
hw.cpu.ncore=2
hw.ramSize=1536
hw.lcd.width=720
hw.lcd.height=1280
hw.lcd.density=320
hw.camera.back=none
hw.camera.front=none
hw.gpu.enabled=yes
hw.gpu.mode=software
skin.name=720x1280
skin.path=_no_skin
showDeviceFrame=no
disk.dataPartition.size=3G
CONFIG
fi
exec emulator -avd KasaneDev -accel on -no-snapshot -no-boot-anim "$@"
