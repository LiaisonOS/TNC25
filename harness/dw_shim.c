/*
 * dw_shim.c - TNC25 implementations of the direwolf core seams.
 *
 * The direwolf modem core expects the application to provide four things:
 *   audio_put()     - TX audio sample sink  (here: grows a capture buffer)
 *   audio_get()     - pull-style RX source  (unused: we push samples into
 *                     multi_modem_process_sample directly; stub returns EOF)
 *   ptt_set()       - PTT / DCD indication  (here: remembered, printed)
 *   dlq_rec_frame() - decoded frame delivery (here: counted + printed)
 *
 * In the Android app these same four functions become: USB audio out,
 * (unused), CM108 HID GPIO via JNI, and the KISS/TCP server broadcast.
 *
 * Author : Sylvain Deguire (VA2OPS)
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "direwolf.h"
#include "audio.h"
#include "ax25_pad.h"
#include "dlq.h"
#include "textcolor.h"
#include "ptt.h"

#include "dw_shim.h"

unsigned char *dw_shim_tx_buf = NULL;
size_t dw_shim_tx_len = 0;
static size_t tx_cap = 0;

static int decoded_count = 0;

void dw_shim_reset (void)
{
	free (dw_shim_tx_buf);
	dw_shim_tx_buf = NULL;
	dw_shim_tx_len = 0;
	tx_cap = 0;
	decoded_count = 0;
}

int dw_shim_decoded (void)
{
	return decoded_count;
}

/* --- TX audio sink ------------------------------------------------- */

int audio_put (int a, int c)
{
	(void)a;
	if (dw_shim_tx_len >= tx_cap) {
	  tx_cap = tx_cap ? tx_cap * 2 : 1 << 20;
	  dw_shim_tx_buf = realloc (dw_shim_tx_buf, tx_cap);
	  if (dw_shim_tx_buf == NULL) { fprintf (stderr, "out of memory\n"); exit (1); }
	}
	dw_shim_tx_buf[dw_shim_tx_len++] = (unsigned char)c;
	return c;
}

int audio_flush (int a)
{
	(void)a;
	return 0;
}

void dw_shim_tx_silence (size_t nbytes)
{
	size_t i;
	for (i = 0; i < nbytes; i++) audio_put (0, 0);
}

/* --- RX pull source (unused, samples are pushed) ------------------- */

int audio_get (int a)
{
	(void)a;
	return -1;	/* end of stream */
}

/* --- PTT / DCD ----------------------------------------------------- */

void ptt_set (int ot, int chan, int ptt_signal)
{
	(void)ot; (void)chan; (void)ptt_signal;
	/* OCTYPE_PTT would key the radio; OCTYPE_DCD lights the LED. */
}

int get_input (int it, int chan)
{
	(void)it; (void)chan;
	return -1;	/* no TXINH or other input lines wired */
}

/* --- decoded frame delivery ---------------------------------------- */

void dlq_rec_frame (int chan, int subchan, int slice, packet_t pp,
                    alevel_t alevel, fec_type_t fec_type, retry_t retries,
                    char *spectrum)
{
	char addrs[AX25_MAX_ADDRS * AX25_MAX_ADDR_LEN];
	unsigned char *pinfo;
	int info_len;

	(void)subchan; (void)slice; (void)alevel; (void)fec_type;
	(void)retries; (void)spectrum;

	decoded_count++;

	ax25_format_addrs (pp, addrs);
	info_len = ax25_get_info (pp, &pinfo);

	printf ("DECODED %3d  ch%d  %s  len=%d  \"%.*s\"\n",
	        decoded_count, chan, addrs, info_len,
	        info_len > 40 ? 40 : info_len, (char *)pinfo);

	ax25_delete (pp);
}
