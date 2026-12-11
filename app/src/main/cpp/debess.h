/*
 * DeBess by Chris Johnson (Airwindows), https://github.com/airwindows/airwindows
 * A port of its processReplacing without the dither; scripts/deesser-test.html has the same port.
 *
 * MIT License, Copyright (c) 2018 Chris Johnson
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of this software and
 * associated documentation files (the "Software"), to deal in the Software without restriction,
 * including without limitation the rights to use, copy, modify, merge, publish, distribute,
 * sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all copies or substantial
 * portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT
 * NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
 * NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM,
 * DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT
 * OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
#pragma once

#include <math.h>
#include <string.h>

#define DEBESS_CHANNELS 2
#define DEBESS_TAPS 41

typedef struct {
    /* Settings in percent, the plugin's controls A to D; may be changed at any time. */
    int intensity, sharpness, depth, filter;

    double s[DEBESS_CHANNELS][DEBESS_TAPS], m[DEBESS_CHANNELS][DEBESS_TAPS];
    double ratio[DEBESS_CHANNELS][2], low[DEBESS_CHANNELS][2];
    int half; /* the plugin runs two interleaved copies of its filter */
} debess_t;

static inline void debess_reset(debess_t *d) {
    memset(d->s, 0, sizeof(d->s));
    memset(d->m, 0, sizeof(d->m));
    memset(d->low, 0, sizeof(d->low));
    for (int c = 0; c < DEBESS_CHANNELS; c++) d->ratio[c][0] = d->ratio[c][1] = 1;
    d->half = 0;
}

/* Values that depend on the settings, worked out once per buffer. */
typedef struct {
    double intensity, sharpness, speed, depth, iir;
    int top;
} debess_coefficients_t;

static inline debess_coefficients_t debess_coefficients(const debess_t *d, float rate) {
    debess_coefficients_t k;
    k.intensity = pow(d->intensity / 100.0, 5) * (8192.0 / (rate / 44100.0));
    k.sharpness = d->sharpness / 100.0 * 40.0;
    if (k.sharpness < 2) k.sharpness = 2;
    if (k.sharpness > DEBESS_TAPS - 1) k.sharpness = DEBESS_TAPS - 1;
    k.speed = 0.1 / k.sharpness;
    k.depth = 1.0 / (d->depth / 100.0 + 0.0001);
    k.iir = d->filter / 100.0;
    k.top = (int) k.sharpness;
    return k;
}

static inline float debess_sample(debess_t *d, const debess_coefficients_t *k, int c, float sample) {
    double *s = d->s[c], *m = d->m[c];
    double input = isfinite(sample) ? sample : 0;
    const double square = k->sharpness * k->sharpness;
    const int top = k->top, half = d->half;

    s[0] = input;
    for (int x = top; x > 0; x--) s[x] = s[x - 1];
    m[1] = (s[1] - s[2]) * ((s[1] - s[2]) / 1.3);
    for (int x = top - 1; x > 1; x--) m[x] = (s[x] - s[x + 1]) * ((s[x - 1] - s[x]) / 1.3);
    double sense = fabs(m[1] - m[2]) * square;
    for (int x = top - 1; x > 0; x--) {
        const double mult = fabs(m[x] - m[x + 1]) * square;
        if (mult < 1.0) sense *= mult;
    }
    sense = 1.0 + k->intensity * k->intensity * sense;
    if (sense > k->intensity) sense = k->intensity;

    /* Keeps the recursions out of the very slow range of tiny numbers. */
    if (fabs(input) < 1.18e-23) input = 1.18e-17;
    d->low[c][half] = d->low[c][half] * (1 - k->iir) + input * k->iir;
    d->ratio[c][half] = d->ratio[c][half] * (1.0 - k->speed) + sense * k->speed;
    if (d->ratio[c][half] > k->depth) d->ratio[c][half] = k->depth;
    /* The original asks the first copy's ratio for both copies. */
    if (d->ratio[c][0] > 1.0) input = d->low[c][half] + (input - d->low[c][half]) / d->ratio[c][half];
    return (float) input;
}
