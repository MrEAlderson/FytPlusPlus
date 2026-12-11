/*
 * The de-esser itself, independent of Android. Same method as scripts/deesser-test.html: the sound is
 * looked at in overlapping blocks of about 21 ms, and two things relative to the song itself are cut:
 *  - burst: the share of the sibilance range is much larger than over the last seconds
 *  - peak: a narrow part of the range sticks out above its neighbours, during such a burst
 * The output is one block late. Nothing is allocated after deess_init.
 */
#pragma once

#include <math.h>
#include <string.h>

#define DEESS_MAX_N 2048
#define DEESS_CHANNELS 2

typedef struct {
    /* Settings; may be changed at any time. */
    int lowHz, highHz, strength, maxCutDb;
    int onlyRemoved; /* for listening: what would be cut instead of what stays */

    int n, hop, fill;
    float rate;
    float window[DEESS_MAX_N], cosine[DEESS_MAX_N / 2], sine[DEESS_MAX_N / 2];
    unsigned short reverse[DEESS_MAX_N];

    float in[DEESS_CHANNELS][DEESS_MAX_N], acc[DEESS_CHANNELS][DEESS_MAX_N];
    float ready[DEESS_CHANNELS][DEESS_MAX_N / 4];
    float re[DEESS_CHANNELS][DEESS_MAX_N], im[DEESS_CHANNELS][DEESS_MAX_N];
    float power[DEESS_MAX_N / 2 + 1], db[DEESS_MAX_N / 2 + 1], sum[DEESS_MAX_N / 2 + 2];
    float held[DEESS_MAX_N / 2 + 1], gain[DEESS_MAX_N / 2 + 1];

    float usual; /* the usual share of the range, in dB */
    int hasUsual;

    unsigned blocks;
    float lastCutDb; /* mean cut over the range in the last block */
} deess_t;

static inline void deess_reset(deess_t *d) {
    memset(d->in, 0, sizeof(d->in));
    memset(d->acc, 0, sizeof(d->acc));
    memset(d->ready, 0, sizeof(d->ready));
    memset(d->held, 0, sizeof(d->held));
    d->fill = 0;
    d->hasUsual = 0;
    d->lastCutDb = 0;
}

static inline void deess_init(deess_t *d, int rate) {
    int bits = 0;
    d->rate = (float) rate;
    d->n = rate > 50000 ? 2048 : 1024;
    d->hop = d->n / 4;
    while ((1 << bits) < d->n) bits++;
    for (int i = 0; i < d->n; i++) {
        d->window[i] = sqrtf(0.5f - 0.5f * cosf(2.0f * (float) M_PI * i / d->n));
        unsigned r = 0;
        for (int b = 0; b < bits; b++) r |= ((i >> b) & 1u) << (bits - 1 - b);
        d->reverse[i] = (unsigned short) r;
    }
    for (int i = 0; i < d->n / 2; i++) {
        d->cosine[i] = cosf(2.0f * (float) M_PI * i / d->n);
        d->sine[i] = sinf(2.0f * (float) M_PI * i / d->n);
    }
    deess_reset(d);
}

static inline void deess_fft(const deess_t *d, float *re, float *im, int inverse) {
    const int n = d->n;
    for (int i = 0; i < n; i++) {
        int j = d->reverse[i];
        if (i < j) {
            float t = re[i]; re[i] = re[j]; re[j] = t;
            t = im[i]; im[i] = im[j]; im[j] = t;
        }
    }
    for (int len = 2; len <= n; len <<= 1) {
        const int step = n / len, half = len / 2;
        for (int i = 0; i < n; i += len) {
            for (int k = 0; k < half; k++) {
                const float wr = d->cosine[k * step];
                const float wi = inverse ? d->sine[k * step] : -d->sine[k * step];
                const int a = i + k, b = a + half;
                const float xr = re[b] * wr - im[b] * wi, xi = re[b] * wi + im[b] * wr;
                re[b] = re[a] - xr; im[b] = im[a] - xi;
                re[a] += xr; im[a] += xi;
            }
        }
    }
    if (inverse) {
        const float scale = 1.0f / n;
        for (int i = 0; i < n; i++) { re[i] *= scale; im[i] *= scale; }
    }
}

/* How much of the bin at f belongs to the range: soft edges, so that the cut does not start abruptly. */
static inline float deess_edge(float f, float lo, float hi) {
    float a = (f - lo * 0.85f) / (lo * 0.15f), b = (hi * 1.15f - f) / (hi * 0.15f);
    float v = a < b ? a : b;
    return v < 0 ? 0 : v > 1 ? 1 : v;
}

static inline void deess_block(deess_t *d) {
    const int n = d->n, half = n / 2;
    const float hz = d->rate / n;
    const float lo = (float) d->lowHz;
    const float hi = (float) (d->highHz > d->lowHz + 1000 ? d->highHz : d->lowHz + 1000);
    int first = (int) (lo * 0.85f / hz), last = (int) ceilf(hi * 1.15f / hz);
    if (first < 1) first = 1;
    if (last > half) last = half;

    const float strength = d->strength / 100.0f;
    const float margin = 6.0f - 6.0f * strength; /* dB above usual before anything happens */
    const float slope = 2.5f * strength;
    const float release = expf(-d->hop / d->rate / 0.040f);
    const float learn = 1.0f - expf(-d->hop / d->rate / 3.0f);

    memset(d->power, 0, sizeof(d->power));
    for (int c = 0; c < DEESS_CHANNELS; c++) {
        float *re = d->re[c], *im = d->im[c];
        for (int i = 0; i < n; i++) { re[i] = d->in[c][i] * d->window[i]; im[i] = 0; }
        deess_fft(d, re, im, 0);
        for (int k = 0; k <= half; k++) d->power[k] += re[k] * re[k] + im[k] * im[k];
    }

    float total = 1e-12f, sib = 1e-12f;
    d->sum[0] = d->sum[1] = 0;
    for (int k = 1; k <= half; k++) {
        total += d->power[k];
        if (k >= first && k <= last) sib += d->power[k] * deess_edge(k * hz, lo, hi);
        d->db[k] = 10.0f * log10f(d->power[k] + 1e-12f);
        d->sum[k + 1] = d->sum[k] + d->db[k];
    }
    const float share = 10.0f * log10f(sib / total);
    const int audible = total > (n / 1024.0f) * (n / 1024.0f); /* skips silence */
    if (!d->hasUsual && audible) { d->usual = share; d->hasUsual = 1; }
    float burst = audible ? share - d->usual - margin : 0;
    if (burst < 0) burst = 0;
    /* Learns slower during a burst, so that a long "s" does not become the usual. */
    if (audible) d->usual += (share - d->usual) * (burst > 0 ? learn / 4 : learn);
    const float active = burst < 3 ? burst / 3 : 1;

    float cutSum = 0, weight = 0;
    for (int k = 1; k <= half; k++) {
        if (k < first || k > last) { d->held[k] = 0; continue; }
        int wide = (int) (k * 0.2f + 0.5f);
        if (wide < 4) wide = 4;
        const int a = k - wide < 1 ? 1 : k - wide, z = k + wide > half ? half : k + wide;
        const float around = (d->sum[z + 1] - d->sum[a]) / (z - a + 1);
        const float near = (d->db[k > 1 ? k - 1 : 1] + d->db[k] + d->db[k < half ? k + 1 : half]) / 3;
        float peak = near - around - 6;
        peak = peak > 0 ? peak * active : 0;
        const float edge = deess_edge(k * hz, lo, hi);
        float wanted = slope * burst + strength * peak;
        if (wanted > d->maxCutDb) wanted = (float) d->maxCutDb;
        wanted *= edge;
        const float decayed = d->held[k] * release; /* at once down, slowly back up */
        d->held[k] = wanted > decayed ? wanted : decayed;
        cutSum += d->held[k] * edge;
        weight += edge;
    }
    d->lastCutDb = weight > 0 ? cutSum / weight : 0;
    d->blocks++;

    for (int k = 0; k <= half; k++) d->gain[k] = 1;
    for (int k = first; k <= last; k++) {
        const float cut = (d->held[k > first ? k - 1 : first] + 2 * d->held[k]
                + d->held[k < last ? k + 1 : last]) / 4;
        d->gain[k] = powf(10.0f, -cut / 20.0f);
    }
    if (d->onlyRemoved) {
        for (int k = 0; k <= half; k++) d->gain[k] = 1 - d->gain[k];
    }

    for (int c = 0; c < DEESS_CHANNELS; c++) {
        float *re = d->re[c], *im = d->im[c];
        for (int k = 0; k <= half; k++) {
            re[k] *= d->gain[k]; im[k] *= d->gain[k];
            if (k > 0 && k < half) { re[n - k] = re[k]; im[n - k] = -im[k]; }
        }
        deess_fft(d, re, im, 1);
        /* Squared sqrt-Hann at 75 % overlap adds up to 2. */
        for (int i = 0; i < n; i++) d->acc[c][i] += re[i] * d->window[i] * 0.5f;
        memcpy(d->ready[c], d->acc[c], d->hop * sizeof(float));
        memmove(d->acc[c], d->acc[c] + d->hop, (n - d->hop) * sizeof(float));
        memset(d->acc[c] + n - d->hop, 0, d->hop * sizeof(float));
        memmove(d->in[c], d->in[c] + d->hop, (n - d->hop) * sizeof(float));
    }
}

/* One stereo frame in, the one from a block earlier out. */
static inline void deess_frame(deess_t *d, float *left, float *right) {
    float *x[DEESS_CHANNELS] = {left, right};
    for (int c = 0; c < DEESS_CHANNELS; c++) {
        /* A broken sample must not poison the running average for good. */
        d->in[c][d->n - d->hop + d->fill] = isfinite(*x[c]) ? *x[c] : 0;
        *x[c] = d->ready[c][d->fill];
    }
    if (++d->fill == d->hop) {
        d->fill = 0;
        deess_block(d);
    }
}
