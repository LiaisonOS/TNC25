#!/usr/bin/env bash
#
# build-harness.sh - build the TNC25 phase-1 desktop harness.
# Plain C, no Qt, no audio hardware. Run from harness/: ./build-harness.sh
# Then: ./harness ; ./harness 300 ; ./harness 9600
#
# Author : Sylvain Deguire (VA2OPS)
#
set -e
cd "$(dirname "$0")"

CORE=../core

# The extracted modem core. kiss_frame.c and fx25_auto.c are copied for the
# app phase but are not part of the harness.
CORE_SRCS="
  demod.c demod_afsk.c demod_psk.c demod_9600.c dsp.c
  hdlc_rec.c hdlc_rec2.c multi_modem.c rrbb.c fcs_calc.c
  ax25_pad.c ax25_pad2.c dtime_now.c
  hdlc_send.c gen_tone.c
  fx25_encode.c fx25_extract.c fx25_init.c fx25_rec.c fx25_send.c
  il2p_codec.c il2p_scramble.c il2p_rec.c il2p_payload.c il2p_init.c
  il2p_header.c il2p_send.c
  textcolor.c strlcpy.c strlcat.c ais.c
"

SRCS="harness.c dw_shim.c"
for f in $CORE_SRCS; do SRCS="$SRCS $CORE/$f"; done

gcc -O2 -DMAJOR_VERSION=1 -DMINOR_VERSION=8 -I"$CORE" -o harness $SRCS -lm -lpthread

echo "Built: $(pwd)/harness"
