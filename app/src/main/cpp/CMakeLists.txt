# TNC25 native modem: the extracted direwolf 1.8.1 core (../../../../core,
# pristine GPL-2 files) + the JNI shim. Same source list the desktop harness
# proved at 300/1200/9600 baud.
cmake_minimum_required(VERSION 3.22)
project(dwcore C)

set(CORE ${CMAKE_CURRENT_SOURCE_DIR}/../../../../core)

add_library(dwcore SHARED
    dw_jni.c
    ${CORE}/demod.c
    ${CORE}/demod_afsk.c
    ${CORE}/demod_psk.c
    ${CORE}/demod_9600.c
    ${CORE}/dsp.c
    ${CORE}/hdlc_rec.c
    ${CORE}/hdlc_rec2.c
    ${CORE}/multi_modem.c
    ${CORE}/rrbb.c
    ${CORE}/fcs_calc.c
    ${CORE}/ax25_pad.c
    ${CORE}/ax25_pad2.c
    ${CORE}/dtime_now.c
    ${CORE}/hdlc_send.c
    ${CORE}/gen_tone.c
    ${CORE}/fx25_encode.c
    ${CORE}/fx25_extract.c
    ${CORE}/fx25_init.c
    ${CORE}/fx25_rec.c
    ${CORE}/fx25_send.c
    ${CORE}/il2p_codec.c
    ${CORE}/il2p_scramble.c
    ${CORE}/il2p_rec.c
    ${CORE}/il2p_payload.c
    ${CORE}/il2p_init.c
    ${CORE}/il2p_header.c
    ${CORE}/il2p_send.c
    ${CORE}/textcolor.c
    ${CORE}/ais.c
)

target_include_directories(dwcore PRIVATE ${CORE})
# Bionic ships strlcpy/strlcat natively; HAVE_* stops direwolf.h from
# remapping them to its debug versions (which clashes with the prototypes
# in Android's string.h). The strlcpy.c/strlcat.c compat files are only
# for the desktop harness.
target_compile_definitions(dwcore PRIVATE MAJOR_VERSION=1 MINOR_VERSION=8
    HAVE_STRLCPY=1 HAVE_STRLCAT=1)
target_compile_options(dwcore PRIVATE -O2)

target_link_libraries(dwcore m log)
