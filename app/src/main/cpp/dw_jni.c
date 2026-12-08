/*
 * dw_jni.c - JNI bridge between DwCore.kt and the direwolf modem core.
 *
 * Seams provided to the core (same roles the desktop harness proved):
 *   audio_put()     - TX PCM sink: collected into a buffer, returned to Kotlin
 *   audio_get()     - unused pull source (samples are pushed from Kotlin)
 *   ptt_set()       - remembered; phase 4 wires it to CM108 HID GPIO
 *   get_input()     - no input lines
 *   dlq_rec_frame() - decoded frames queued; Kotlin drains with pollDecoded()
 *
 * Threading: all entry points are called from one worker thread in Kotlin
 * (DwCore guarantees it); the decoded queue still takes a mutex so a future
 * audio callback thread cannot corrupt it.
 *
 * Author : Sylvain Deguire (VA2OPS)
 */
#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <pthread.h>
#include <android/log.h>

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
#include "dlq.h"
#include "ptt.h"

#define TAG "dwcore"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

static struct audio_s modem;
static int configured = 0;
static int cur_ptt = 0;

/* ---- TX capture -------------------------------------------------------- */

static unsigned char *tx_buf = NULL;
static size_t tx_len = 0, tx_cap = 0;

int audio_put (int a, int c)
{
	(void)a;
	if (tx_len >= tx_cap) {
	  tx_cap = tx_cap ? tx_cap * 2 : (1 << 20);
	  tx_buf = realloc (tx_buf, tx_cap);
	  if (tx_buf == NULL) abort ();
	}
	tx_buf[tx_len++] = (unsigned char)c;
	return c;
}

int audio_flush (int a) { (void)a; return 0; }
int audio_get (int a) { (void)a; return -1; }
int get_input (int it, int chan) { (void)it; (void)chan; return -1; }

void ptt_set (int ot, int chan, int ptt_signal)
{
	(void)chan;
	if (ot == OCTYPE_PTT) cur_ptt = ptt_signal;
}

/* ---- decoded frame queue ----------------------------------------------- */

struct decoded_s {
	struct decoded_s *next;
	int len;
	unsigned char raw[AX25_MAX_PACKET_LEN];
};

static struct decoded_s *dq_head = NULL, *dq_tail = NULL;
static int decoded_total = 0;
static pthread_mutex_t dq_mutex = PTHREAD_MUTEX_INITIALIZER;

void dlq_rec_frame (int chan, int subchan, int slice, packet_t pp,
                    alevel_t alevel, fec_type_t fec_type, retry_t retries,
                    char *spectrum)
{
	struct decoded_s *d;
	int flen;
	unsigned char *fdata;

	(void)chan; (void)subchan; (void)slice; (void)alevel;
	(void)fec_type; (void)retries; (void)spectrum;

	flen = ax25_get_frame_len (pp);
	fdata = ax25_get_frame_data_ptr (pp);

	d = calloc (1, sizeof(*d));
	if (d != NULL && flen > 0 && flen <= (int)sizeof(d->raw)) {
	  memcpy (d->raw, fdata, flen);
	  d->len = flen;
	  pthread_mutex_lock (&dq_mutex);
	  if (dq_tail) dq_tail->next = d; else dq_head = d;
	  dq_tail = d;
	  decoded_total++;
	  pthread_mutex_unlock (&dq_mutex);
	  LOGI ("decoded: %d bytes", flen);
	}
	else {
	  free (d);
	}
	ax25_delete (pp);
}

/* ---- JNI entry points --------------------------------------------------- */

JNIEXPORT void JNICALL
Java_com_liaisonos_tnc25_DwCore_nativeInit (JNIEnv *env, jobject thiz,
                                                 jint sample_rate, jint baud)
{
	(void)env; (void)thiz;

	memset (&modem, 0, sizeof(modem));
	modem.adev[0].num_channels = 1;
	modem.adev[0].samples_per_sec = sample_rate;
	modem.adev[0].bits_per_sample = 16;

	modem.chan_medium[0] = MEDIUM_RADIO;
	modem.achan[0].baud = baud;
	strlcpy (modem.achan[0].profiles, "A", sizeof(modem.achan[0].profiles));
	modem.achan[0].num_freq = 1;
	modem.achan[0].offset = 0;
	modem.achan[0].fix_bits = RETRY_NONE;
	modem.achan[0].sanity_test = SANITY_NONE;
	modem.achan[0].passall = 0;

	if (baud < 600) {
	  modem.achan[0].modem_type = MODEM_AFSK;	/* 300 bps HF, 200 Hz shift */
	  modem.achan[0].mark_freq = 1600;
	  modem.achan[0].space_freq = 1800;
	}
	else if (baud < 1800) {
	  modem.achan[0].modem_type = MODEM_AFSK;	/* classic 1200 */
	  modem.achan[0].mark_freq = 1200;
	  modem.achan[0].space_freq = 2200;
	}
	else {
	  modem.achan[0].modem_type = MODEM_SCRAMBLE;	/* 9600 G3RUH */
	}

	text_color_init (0);
	fx25_init (0);
	il2p_init (0);
	gen_tone_init (&modem, 25, 1);
	multi_modem_init (&modem);

	pthread_mutex_lock (&dq_mutex);
	while (dq_head) { struct decoded_s *d = dq_head; dq_head = d->next; free (d); }
	dq_tail = NULL;
	decoded_total = 0;
	pthread_mutex_unlock (&dq_mutex);

	configured = 1;
	LOGI ("init: %d Hz, %d baud, modem_type=%d",
	      sample_rate, baud, modem.achan[0].modem_type);
}

/* Modulate the packet already queued in pp (consumes it) and return PCM. */
static jshortArray modulate_pp (JNIEnv *env, packet_t pp)
{
	jshortArray out;
	jsize nsamp;

	tx_len = 0;
	layer2_preamble_postamble (0, 32, 0, &modem);
	layer2_send_frame (0, pp, 0, &modem);
	layer2_preamble_postamble (0, 2, 1, &modem);
	ax25_delete (pp);

	nsamp = (jsize)(tx_len / 2);
	out = (*env)->NewShortArray (env, nsamp);
	if (out != NULL && nsamp > 0) {
	  /* bytes are little-endian int16 pairs; repack for Java */
	  jshort *tmp = malloc (nsamp * sizeof(jshort));
	  if (tmp != NULL) {
	    jsize i;
	    for (i = 0; i < nsamp; i++) {
	      tmp[i] = (jshort)(short)(tx_buf[2*i] | (tx_buf[2*i+1] << 8));
	    }
	    (*env)->SetShortArrayRegion (env, out, 0, nsamp, tmp);
	    free (tmp);
	  }
	}
	return out;
}

/* Modulate one frame given in TNC2 monitor format, e.g.
   "VA2OPS-7>LTNC:hello". Used by the self-test. */
JNIEXPORT jshortArray JNICALL
Java_com_liaisonos_tnc25_DwCore_nativeTxText (JNIEnv *env, jobject thiz,
                                                   jstring jtext)
{
	const char *text;
	packet_t pp;

	(void)thiz;
	if (!configured) return NULL;

	text = (*env)->GetStringUTFChars (env, jtext, NULL);
	pp = ax25_from_text ((char *)text, 1);
	(*env)->ReleaseStringUTFChars (env, jtext, text);
	if (pp == NULL) return NULL;

	return modulate_pp (env, pp);
}

/* Modulate one raw AX.25 frame (address field onward, no FCS) as delivered
   by a KISS client. This is the real TX path. */
JNIEXPORT jshortArray JNICALL
Java_com_liaisonos_tnc25_DwCore_nativeTxFrame (JNIEnv *env, jobject thiz,
                                                    jbyteArray jraw)
{
	jsize len;
	jbyte *raw;
	packet_t pp;
	alevel_t alevel;

	(void)thiz;
	if (!configured) return NULL;

	len = (*env)->GetArrayLength (env, jraw);
	if (len < AX25_MIN_PACKET_LEN || len > AX25_MAX_PACKET_LEN) return NULL;

	raw = (*env)->GetByteArrayElements (env, jraw, NULL);
	memset (&alevel, 0, sizeof(alevel));
	pp = ax25_from_frame ((unsigned char *)raw, len, alevel);
	(*env)->ReleaseByteArrayElements (env, jraw, raw, JNI_ABORT);
	if (pp == NULL) return NULL;

	return modulate_pp (env, pp);
}

JNIEXPORT jint JNICALL
Java_com_liaisonos_tnc25_DwCore_nativeRxSamples (JNIEnv *env, jobject thiz,
                                                      jshortArray jpcm)
{
	jsize n, i;
	jshort *pcm;

	(void)thiz;
	if (!configured) return 0;

	n = (*env)->GetArrayLength (env, jpcm);
	pcm = (*env)->GetShortArrayElements (env, jpcm, NULL);
	for (i = 0; i < n; i++) {
	  multi_modem_process_sample (0, pcm[i]);
	}
	(*env)->ReleaseShortArrayElements (env, jpcm, pcm, JNI_ABORT);

	return decoded_total;
}

/* Oldest decoded frame as raw AX.25 bytes, or null when drained. */
JNIEXPORT jbyteArray JNICALL
Java_com_liaisonos_tnc25_DwCore_nativePollDecodedRaw (JNIEnv *env, jobject thiz)
{
	struct decoded_s *d;
	jbyteArray out = NULL;

	(void)thiz;
	pthread_mutex_lock (&dq_mutex);
	d = dq_head;
	if (d != NULL) {
	  dq_head = d->next;
	  if (dq_head == NULL) dq_tail = NULL;
	}
	pthread_mutex_unlock (&dq_mutex);

	if (d != NULL) {
	  out = (*env)->NewByteArray (env, d->len);
	  if (out != NULL) {
	    (*env)->SetByteArrayRegion (env, out, 0, d->len, (jbyte *)d->raw);
	  }
	  free (d);
	}
	return out;
}

/* Human-readable "SRC>DST,PATH:info" for a raw AX.25 frame (for the log). */
JNIEXPORT jstring JNICALL
Java_com_liaisonos_tnc25_DwCore_nativeFrameDesc (JNIEnv *env, jobject thiz,
                                                      jbyteArray jraw)
{
	jsize len;
	jbyte *raw;
	packet_t pp;
	alevel_t alevel;
	char desc[AX25_MAX_PACKET_LEN + 64];
	char addrs[AX25_MAX_ADDRS * AX25_MAX_ADDR_LEN];
	unsigned char *pinfo;
	int info_len;

	(void)thiz;
	len = (*env)->GetArrayLength (env, jraw);
	raw = (*env)->GetByteArrayElements (env, jraw, NULL);
	memset (&alevel, 0, sizeof(alevel));
	pp = ax25_from_frame ((unsigned char *)raw, len, alevel);
	(*env)->ReleaseByteArrayElements (env, jraw, raw, JNI_ABORT);

	if (pp == NULL) return (*env)->NewStringUTF (env, "(not AX.25)");

	ax25_format_addrs (pp, addrs);
	info_len = ax25_get_info (pp, &pinfo);
	snprintf (desc, sizeof(desc), "%s%.*s", addrs,
	          info_len > 220 ? 220 : info_len, (char *)pinfo);
	ax25_delete (pp);

	/* Mesh25 payloads are binary (compressed/signed); NewStringUTF ABORTS
	   on bytes that are not valid Modified UTF-8, so keep printable ASCII
	   only and show the rest as '.'. */
	{
	  char *p;
	  for (p = desc; *p != '\0'; p++) {
	    unsigned char c = (unsigned char)*p;
	    if (c < 0x20 || c > 0x7E) *p = '.';
	  }
	}
	return (*env)->NewStringUTF (env, desc);
}

JNIEXPORT jint JNICALL
Java_com_liaisonos_tnc25_DwCore_nativePtt (JNIEnv *env, jobject thiz)
{
	(void)env; (void)thiz;
	return cur_ptt;
}
