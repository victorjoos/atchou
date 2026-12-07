#include <assert.h>
#include <stdio.h>
#include <string.h>

#include "../main/diag.h"
#include "../main/form.h"
#include "../main/sleep_plan.h"

int main(void)
{
    time_t t;
    assert(sleep_parse_utc("1970-01-01T00:00:00Z", &t) && t == 0);
    assert(sleep_parse_utc("2024-02-29T12:30:45Z", &t) && t == 1709209845);
    assert(sleep_parse_utc("2026-07-01T06:00:00Z", &t) && t == 1782885600);
    assert(!sleep_parse_utc("2026-07-01 06:00:00", &t));
    assert(!sleep_parse_utc("2026-13-01T06:00:00Z", &t));
    assert(!sleep_parse_utc(NULL, &t));

    assert(sleep_seconds_until(1000, 1000 + 7200) == 7200);
    assert(sleep_seconds_until(1000, 1000 + 5) == SLEEP_MIN_SECONDS);
    assert(sleep_seconds_until(1000, 500) == SLEEP_MIN_SECONDS);
    assert(sleep_seconds_until(0, 10 * 86400) == SLEEP_MAX_SECONDS);

    assert(sleep_failure_backoff(1, 21600) == 900);
    assert(sleep_failure_backoff(2, 21600) == 3600);
    assert(sleep_failure_backoff(7, 21600) == 21600);

    char v[16];
    const char *body = "ssid=Caf%C3%A9+Wi-Fi&pass=a%26b%3Dc&url=https%3A%2F%2Fx.fr&tok=";
    assert(form_get(body, "ssid", v, sizeof v) && !strcmp(v, "Caf\xC3\xA9 Wi-Fi"));
    assert(form_get(body, "pass", v, sizeof v) && !strcmp(v, "a&b=c"));
    assert(form_get(body, "url", v, sizeof v) && !strcmp(v, "https://x.fr"));
    assert(form_get(body, "tok", v, sizeof v) && !strcmp(v, ""));
    assert(!form_get(body, "nope", v, sizeof v));
    assert(!form_get(body, "url", v, 5));
    assert(!form_get(body, "ss", v, sizeof v));

    puts("ok");
    assert(diag_from_wifi(15, true) == DIAG_WIFI_AUTH);
    assert(diag_from_wifi(202, false) == DIAG_WIFI_AUTH);
    assert(diag_from_wifi(201, false) == DIAG_WIFI_NO_AP);
    assert(diag_from_wifi(0, true) == DIAG_WIFI_NO_IP);
    assert(diag_from_wifi(0, false) == DIAG_WIFI_FAIL);
    assert(diag_from_http(401) == DIAG_HTTP_AUTH && diag_from_http(502) == DIAG_HTTP_SERVER);
    assert(diag_from_http(404) == DIAG_HTTP_OTHER);
    for (int d = DIAG_NONE; d < DIAG_COUNT; d++) {
        const char *lines[4];
        assert(diag_text((diag_t)d, lines) && diag_slug((diag_t)d));
        for (int k = 0; k < 4; k++) {
            assert(!lines[k] || strlen(lines[k]) <= 33);  // 3x font on an 800px panel
        }
    }

    return 0;
}
