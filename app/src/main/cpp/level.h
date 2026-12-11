/*
 * The leveler, independent of Android. A slow gain brings the loudness towards a target, and a
 * limiter that looks a few milliseconds ahead keeps the peaks below full scale. The loudness is judged
 * with the bass turned down, much as the ear does, so that a heavy beat does not pump the volume.
 * The output is LEVEL_AHEAD_MS late. Nothing is allocated after level_init.
 */
#pragma once

#include <math.h>
#include <string.h>

#define LEVEL_AHEAD_MS 5
#define LEVEL_MAX_AHEAD 960 /* 5 ms at 192 kHz */
#define LEVEL_CEILING 0.891f /* -1 dBFS */
#define LEVEL_MAX_CUT_DB 12.0f

typedef struct {
    float b0, b1, b2, a1, a2;
    float z1[2], z2[2];
} level_filter_t;

typedef struct {
    /* Settings; may be changed at any time. */
    int amount;      /* how much of the distance to the target is made up, percent */
    int targetDb;    /* the loudness aimed at, as dB below full scale (positive) */
    int maxBoostDb;
    int reactionSec; /* how fast quiet passages are brought up */

    float rate;
    int ahead;
    level_filter_t high, shelf;

    float power;  /* mean square of the weighted signal */
    float now;    /* the same over a much shorter time, to notice a pause at once */
    float gainDb; /* the slow gain */

    float line[2][LEVEL_MAX_AHEAD];
    float averaged[LEVEL_MAX_AHEAD];
    double sum;
    float envelope;
    /* The smallest gain needed over the last `ahead` frames, as a queue of rising values. */
    float queueGain[LEVEL_MAX_AHEAD];
    unsigned queueAt[LEVEL_MAX_AHEAD];
    int head, count, pos;
    unsigned frame;
} level_t;

static inline float level_filter(level_filter_t *f, int c, float x) {
    const float y = f->b0 * x + f->z1[c];
    f->z1[c] = f->b1 * x - f->a1 * y + f->z2[c];
    f->z2[c] = f->b2 * x - f->a2 * y;
    return y;
}

static inline void level_reset(level_t *d) {
    memset(d->high.z1, 0, sizeof(d->high.z1));
    memset(d->high.z2, 0, sizeof(d->high.z2));
    memset(d->shelf.z1, 0, sizeof(d->shelf.z1));
    memset(d->shelf.z2, 0, sizeof(d->shelf.z2));
    memset(d->line, 0, sizeof(d->line));
    for (int i = 0; i < LEVEL_MAX_AHEAD; i++) d->averaged[i] = 1;
    d->sum = d->ahead;
    d->envelope = 1;
    d->power = 0;
    d->now = 0;
    d->gainDb = 0;
    d->head = d->count = d->pos = 0;
    d->frame = 0;
}

/* The usual biquad formulas (R. Bristow-Johnson). */
static inline void level_init(level_t *d, int rate) {
    d->rate = (float) rate;
    d->ahead = rate * LEVEL_AHEAD_MS / 1000;
    if (d->ahead > LEVEL_MAX_AHEAD) d->ahead = LEVEL_MAX_AHEAD;
    if (d->ahead < 1) d->ahead = 1;

    /* High pass at 150 Hz. */
    float w = 2.0f * (float) M_PI * 150.0f / rate;
    float cw = cosf(w), alpha = sinf(w) / (2.0f * 0.707f), a0 = 1 + alpha;
    d->high.b0 = d->high.b2 = (1 + cw) / 2 / a0;
    d->high.b1 = -(1 + cw) / a0;
    d->high.a1 = -2 * cw / a0;
    d->high.a2 = (1 - alpha) / a0;

    /* High shelf, +4 dB from about 1.5 kHz. */
    const float A = powf(10.0f, 4.0f / 40.0f);
    w = 2.0f * (float) M_PI * 1500.0f / rate;
    cw = cosf(w);
    alpha = sinf(w) / 2.0f * sqrtf(2.0f);
    const float k = 2 * sqrtf(A) * alpha;
    a0 = (A + 1) - (A - 1) * cw + k;
    d->shelf.b0 = A * ((A + 1) + (A - 1) * cw + k) / a0;
    d->shelf.b1 = -2 * A * ((A - 1) + (A + 1) * cw) / a0;
    d->shelf.b2 = A * ((A + 1) + (A - 1) * cw - k) / a0;
    d->shelf.a1 = 2 * ((A - 1) - (A + 1) * cw) / a0;
    d->shelf.a2 = ((A + 1) - (A - 1) * cw - k) / a0;
    level_reset(d);
}

/* Values that depend on the settings, worked out once per buffer. */
typedef struct {
    float smooth, quick, up, down, release;
} level_coefficients_t;

static inline level_coefficients_t level_coefficients(const level_t *d) {
    level_coefficients_t k;
    const float reaction = d->reactionSec < 1 ? 1 : (float) d->reactionSec;
    k.smooth = 1.0f - expf(-1.0f / (0.4f * d->rate));
    k.quick = 1.0f - expf(-1.0f / (0.02f * d->rate));
    k.up = 1.0f - expf(-1.0f / (reaction * d->rate));
    k.down = 1.0f - expf(-4.0f / (reaction * d->rate));
    k.release = 1.0f - expf(-1.0f / (0.08f * d->rate));
    return k;
}

static inline void level_frame(level_t *d, const level_coefficients_t *k, float *left, float *right) {
    /* A broken sample must not poison the running averages for good. */
    float l = isfinite(*left) && fabsf(*left) < 64 ? *left : 0;
    float r = isfinite(*right) && fabsf(*right) < 64 ? *right : 0;

    const float wl = level_filter(&d->shelf, 0, level_filter(&d->high, 0, l));
    const float wr = level_filter(&d->shelf, 1, level_filter(&d->high, 1, r));
    const float square = 0.5f * (wl * wl + wr * wr);
    d->power += (square - d->power) * k->smooth;
    d->now += (square - d->now) * k->quick;
    /* Silence and noise between songs are left alone: the gain stays where it is. */
    if (d->power > 1e-5f && d->now > 1e-5f) {
        float wanted = (-(float) d->targetDb - 10.0f * log10f(d->power)) * d->amount / 100.0f;
        if (wanted > d->maxBoostDb) wanted = (float) d->maxBoostDb;
        if (wanted < -LEVEL_MAX_CUT_DB) wanted = -LEVEL_MAX_CUT_DB;
        d->gainDb += (wanted - d->gainDb) * (wanted > d->gainDb ? k->up : k->down);
    }
    const float gain = powf(10.0f, d->gainDb / 20.0f);
    l *= gain;
    r *= gain;

    const float peak = fabsf(l) > fabsf(r) ? fabsf(l) : fabsf(r);
    const float needed = peak > LEVEL_CEILING ? LEVEL_CEILING / peak : 1;
    const int n = d->ahead;
    while (d->count && d->queueGain[(d->head + d->count - 1) % n] >= needed) d->count--;
    if (d->count && d->frame - d->queueAt[d->head] >= (unsigned) n) {
        d->head = (d->head + 1) % n;
        d->count--;
    }
    d->queueGain[(d->head + d->count) % n] = needed;
    d->queueAt[(d->head + d->count) % n] = d->frame;
    d->count++;
    d->frame++;

    /* Down at once, back up gently; then averaged, which turns the step into a ramp that is
     * complete exactly when the peak comes out of the delay line. */
    const float lowest = d->queueGain[d->head];
    d->envelope += (1 - d->envelope) * k->release;
    if (lowest < d->envelope) d->envelope = lowest;
    d->sum += d->envelope - d->averaged[d->pos];
    d->averaged[d->pos] = d->envelope;

    d->line[0][d->pos] = l;
    d->line[1][d->pos] = r;
    const int out = (d->pos + 1) % n;
    const float limit = (float) (d->sum / n);
    *left = d->line[0][out] * limit;
    *right = d->line[1][out] * limit;
    /* Rounding only; the ramp already keeps below. */
    if (*left > LEVEL_CEILING) *left = LEVEL_CEILING; else if (*left < -LEVEL_CEILING) *left = -LEVEL_CEILING;
    if (*right > LEVEL_CEILING) *right = LEVEL_CEILING; else if (*right < -LEVEL_CEILING) *right = -LEVEL_CEILING;
    d->pos = out;
}
