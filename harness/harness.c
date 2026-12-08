/*
 * harness.c - TNC25 phase-1 proof: the extracted direwolf core,
 * no audio hardware, no radio.
 *
 * TX path: build AX.25 frames -> hdlc_send/gen_tone -> audio_put captures
 * the modulated 16-bit PCM into a buffer.
 * RX path: feed that same buffer, sample by sample, into
 * multi_modem_process_sample -> demod -> hdlc_rec -> dlq_rec_frame.
 *
 * PASS = every frame sent comes back decoded. Proves the extraction is
 * complete and the modem round-trips before any Android work starts.
 *
 * Usage: harness [baud]    (default 1200; try 300 and 9600 too)
 *
 * Author : Sylvain Deguire (VA2OPS)
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "direwolf.h"
#include "audio.h"
#include "ax25_pad.h"
#include "demod.h"
#include "multi_modem.h"
#include "gen_tone.h"
#include "hdlc_send.h"
#include "fx25.h"
#include "il2p.h"
#include "textcolor.h"

#include "dw_shim.h"

#define NFRAMES 20

static struct audio_s modem;

int main (int argc, char **argv)
{
	int baud = (argc > 1) ? atoi (argv[1]) : 1200;
	int n, errors = 0;
	size_t i;

	text_color_init (0);

/*
 * Audio + modem config, same defaults atest uses.
 */
	memset (&modem, 0, sizeof(modem));
	modem.adev[0].num_channels = 1;
	modem.adev[0].samples_per_sec = DEFAULT_SAMPLES_PER_SEC;
	modem.adev[0].bits_per_sample = DEFAULT_BITS_PER_SAMPLE;

	modem.chan_medium[0] = MEDIUM_RADIO;
	modem.achan[0].baud = baud;
	strlcpy (modem.achan[0].profiles, "A", sizeof(modem.achan[0].profiles));
	modem.achan[0].num_freq = 1;
	modem.achan[0].offset = 0;
	modem.achan[0].fix_bits = RETRY_NONE;
	modem.achan[0].sanity_test = SANITY_NONE;   /* Mesh25 payloads are not APRS */
	modem.achan[0].passall = 0;

	if (baud < 600) {                            /* 300 bps HF, 200 Hz shift */
	  modem.achan[0].modem_type = MODEM_AFSK;
	  modem.achan[0].mark_freq = 1600;
	  modem.achan[0].space_freq = 1800;
	}
	else if (baud < 1800) {                      /* classic 1200 AFSK */
	  modem.achan[0].modem_type = MODEM_AFSK;
	  modem.achan[0].mark_freq = DEFAULT_MARK_FREQ;
	  modem.achan[0].space_freq = DEFAULT_SPACE_FREQ;
	}
	else {                                       /* 9600 G3RUH */
	  modem.achan[0].modem_type = MODEM_SCRAMBLE;
	  modem.achan[0].mark_freq = 0;
	  modem.achan[0].space_freq = 0;
	}

	printf ("TNC25 harness: %d baud, %d Hz, modem_type=%d\n",
	        baud, modem.adev[0].samples_per_sec, modem.achan[0].modem_type);

/*
 * TX: modulate NFRAMES into the capture buffer.
 */
	fx25_init (0);
	il2p_init (0);
	gen_tone_init (&modem, 25, 1);

	dw_shim_tx_silence (modem.adev[0].samples_per_sec / 2 * 2);  /* 0.5 s lead-in */

	for (n = 1; n <= NFRAMES; n++) {
	  char str[128];
	  packet_t pp;

	  snprintf (str, sizeof(str),
	            "VA2OPS-7>LTNC,WIDE1-1:TNC25 harness frame %03d of %03d", n, NFRAMES);
	  pp = ax25_from_text (str, 1);
	  if (pp == NULL) { printf ("ax25_from_text failed on %d\n", n); return 1; }

	  layer2_preamble_postamble (0, 32, 0, &modem);
	  layer2_send_frame (0, pp, 0, &modem);
	  layer2_preamble_postamble (0, 2, 1, &modem);
	  ax25_delete (pp);

	  dw_shim_tx_silence (modem.adev[0].samples_per_sec / 10 * 2); /* 0.1 s gap */
	}

	dw_shim_tx_silence (modem.adev[0].samples_per_sec * 2);      /* 1 s tail */

	printf ("TX: %d frames -> %zu bytes of PCM (%.1f s of audio)\n",
	        NFRAMES, dw_shim_tx_len,
	        (double)dw_shim_tx_len / 2.0 / modem.adev[0].samples_per_sec);

/*
 * RX: same config, feed the buffer through the demodulator.
 */
	multi_modem_init (&modem);

	for (i = 0; i + 1 < dw_shim_tx_len; i += 2) {
	  int sample = (int)(short)(dw_shim_tx_buf[i] | (dw_shim_tx_buf[i+1] << 8));
	  multi_modem_process_sample (0, sample);
	}

	printf ("RX: decoded %d of %d\n", dw_shim_decoded (), NFRAMES);

	errors = (dw_shim_decoded () == NFRAMES) ? 0 : 1;
	printf (errors ? "*** FAIL ***\n" : "PASS\n");
	return errors;
}
