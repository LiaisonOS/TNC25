/*
 * dw_shim.h - TNC25 harness side of the direwolf core seams.
 * Author : Sylvain Deguire (VA2OPS)
 */
#ifndef DW_SHIM_H
#define DW_SHIM_H

#include <stddef.h>

/* TX capture buffer: audio_put() from the core lands here (byte stream,
   16-bit little-endian mono samples per the audio_s config). */
extern unsigned char *dw_shim_tx_buf;
extern size_t dw_shim_tx_len;

void dw_shim_tx_silence (size_t nbytes);  /* append silence to the TX buffer */
void dw_shim_reset (void);

int dw_shim_decoded (void);   /* frames delivered to dlq_rec_frame so far */

#endif
