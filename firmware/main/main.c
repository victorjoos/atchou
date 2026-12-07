#include <stdio.h>
#include <string.h>
#include <sys/time.h>
#include <time.h>

#include "board.h"
#include "driver/gpio.h"
#include "diag.h"
#include "driver/rtc_io.h"
#include "epaper.h"
#include "esp_heap_caps.h"
#include "esp_log.h"
#include "esp_sleep.h"
#include "esp_timer.h"
#include "frame_client.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "pcf85063.h"
#include "portal.h"
#include "screens.h"
#include "sdkconfig.h"
#include "sleep_plan.h"
#include "storage.h"
#include "wifi_sta.h"

static const char *TAG = "atchou";

#define PLAUSIBLE_TIME 1767225600  // 2026-01-01: anything earlier is an unset clock
#define LONG_PRESS_MS 8000
#define WAKE_GRACE_S 120

static bool clock_is_set(void)
{
    return time(NULL) >= PLAUSIBLE_TIME;
}

static void load_clock_from_rtc(void)
{
    time_t t;
    if (pcf85063_read_time(&t) == ESP_OK && t >= PLAUSIBLE_TIME) {
        struct timeval tv = {.tv_sec = t};
        settimeofday(&tv, NULL);
    }
}

static bool key_woke_us(void)
{
    if (!(esp_sleep_get_wakeup_causes() & BIT(ESP_SLEEP_WAKEUP_EXT1))) {
        return false;
    }
    return (esp_sleep_get_ext1_wakeup_status() & (1ULL << BOARD_KEY_GPIO)) != 0;
}

static bool key_held_long(void)
{
    // After deep sleep the pin is still in RTC mode with its digital input off,
    // which reads as a permanently pressed key until it is reconfigured.
    rtc_gpio_deinit(BOARD_KEY_GPIO);
    gpio_config_t in = {
        .pin_bit_mask = 1ULL << BOARD_KEY_GPIO,
        .mode = GPIO_MODE_INPUT,
        .pull_up_en = GPIO_PULLUP_ENABLE,
    };
    gpio_config(&in);
    vTaskDelay(pdMS_TO_TICKS(20));
    board_led_activity(true);
    int64_t start = esp_timer_get_time();
    while (gpio_get_level(BOARD_KEY_GPIO) == 0) {
        if ((esp_timer_get_time() - start) / 1000 >= LONG_PRESS_MS) {
            return true;
        }
        vTaskDelay(pdMS_TO_TICKS(50));
    }
    board_led_activity(false);
    return false;
}

static void enter_deep_sleep(uint32_t seconds)
{
    time_t now = time(NULL);
    pcf85063_clear_alarm();
    if (clock_is_set()) {
        // Alarm on the RTC INT line wakes us even if the ESP timer drifts.
        pcf85063_set_alarm(now + seconds);
    }

    uint64_t mask = (1ULL << BOARD_KEY_GPIO) | (1ULL << BOARD_RTC_INT_GPIO);
    for (int pin = 0; pin < 64; pin++) {
        if (mask & (1ULL << pin)) {
            rtc_gpio_init(pin);
            rtc_gpio_set_direction(pin, RTC_GPIO_MODE_INPUT_ONLY);
            rtc_gpio_pullup_en(pin);
            rtc_gpio_pulldown_dis(pin);
        }
    }
    esp_sleep_enable_ext1_wakeup_io(mask, ESP_EXT1_WAKEUP_ANY_LOW);
    // Backup wake-up if the RTC alarm does not fire.
    esp_sleep_enable_timer_wakeup((uint64_t)(seconds + WAKE_GRACE_S) * 1000000ULL);

    ESP_LOGI(TAG, "Deep sleep for %u s", (unsigned)seconds);
    board_prepare_for_sleep();
    esp_deep_sleep_start();
}

static uint32_t fail_and_plan(void)
{
    unsigned n = storage_get_failures() + 1;
    storage_set_failures(n);
    return sleep_failure_backoff(n, CONFIG_ATCHOU_FALLBACK_SLEEP_SECONDS);
}

// Records why the cycle failed, draws the cause on the panel when it is new (or the user pressed
// the key), and returns how long to sleep before trying again.
static uint32_t fail_with(uint8_t *panel, diag_t d, const char *detail, bool force_screen)
{
    uint32_t sleep_s = diag_needs_user(d) ? CONFIG_ATCHOU_FALLBACK_SLEEP_SECONDS : fail_and_plan();
    ESP_LOGW(TAG, "Failure: %s (%s)", diag_slug(d), detail);

    if (force_screen || storage_get_diag() != (unsigned)d) {
        const char *lines[4];
        const char *title = diag_text(d, lines);
        char retry[16], footer[64];
        if (sleep_s >= 7200) {
            snprintf(retry, sizeof retry, "%u h", (unsigned)(sleep_s / 3600));
        } else {
            snprintf(retry, sizeof retry, "%u min", (unsigned)(sleep_s / 60));
        }
        snprintf(footer, sizeof footer, "%s (%s) · essai dans %s", diag_slug(d), detail, retry);
        screen_render_diag(panel, title, lines, footer);
        epaper_display(panel);
        epaper_enter_deepsleep();
        storage_set_diag(d);
    }
    return sleep_s;
}

void app_main(void)
{
    bool key_wake = key_woke_us();

    ESP_ERROR_CHECK(storage_init());
    board_init();
    pcf85063_clear_alarm();
    load_clock_from_rtc();

    uint8_t *panel = heap_caps_malloc(PANEL_BUFFER_SIZE, MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT);
    if (!panel) {
        ESP_LOGE(TAG, "No PSRAM for the panel buffer");
        enter_deep_sleep(CONFIG_ATCHOU_FALLBACK_SLEEP_SECONDS);
    }

    if (key_wake && key_held_long()) {
        ESP_LOGW(TAG, "Long press: forgetting Wi-Fi");
        storage_forget_wifi();
        storage_set_etag(NULL);
    }
    board_led_activity(false);

    frame_config_t cfg;
    bool has_wifi = storage_load_config(&cfg);
    if (!cfg.token[0]) {
        ESP_LOGE(TAG, "No device token compiled in");
        screen_render_message(panel, "Jeton absent", "Ce cadre a été flashé sans jeton.",
                              "Reflashez-le avec le jeton", "de l'appareil.");
        epaper_display(panel);
        epaper_enter_deepsleep();
        enter_deep_sleep(CONFIG_ATCHOU_FALLBACK_SLEEP_SECONDS);
    }
    if (!has_wifi) {
        portal_run(panel);  // reboots after saving; returns only on timeout
        enter_deep_sleep(CONFIG_ATCHOU_FALLBACK_SLEEP_SECONDS);
    }

    int pct = board_battery_percent();
    int mv = board_battery_mv();
    ESP_LOGI(TAG, "Battery %d%% (%d mV)%s", pct, mv, board_usb_connected() ? ", USB" : "");

    uint32_t sleep_s = 0;
    bool wifi_ok = wifi_sta_connect(cfg.ssid, cfg.pass, 20000) == ESP_OK;
    if (!wifi_ok) {
        int reason = wifi_sta_last_reason();
        diag_t d = diag_from_wifi(reason, wifi_sta_associated());
        wifi_sta_stop();
        char detail[24];
        snprintf(detail, sizeof detail, "wifi %d", reason);
        enter_deep_sleep(fail_with(panel, d, detail, key_wake));
    }

    if (wifi_sta_sync_time(4000) && clock_is_set()) {
        pcf85063_write_time(time(NULL));
    }

    char etag[96] = "";
    if (!key_wake && storage_get_diag() == DIAG_NONE) {
        storage_get_etag(etag, sizeof etag);  // a key press, or an error screen to replace, forces a redraw
    }

    frame_result_t res;
    esp_err_t err = frame_fetch(&cfg, pct, mv, etag, panel, &res);
    int64_t fetched_us = esp_timer_get_time();
    wifi_sta_stop();

    diag_t d = DIAG_NONE;
    char detail[24] = "";
    if (err == ESP_ERR_NOT_FOUND) {
        d = DIAG_DNS;
    } else if (err == ESP_ERR_INVALID_SIZE) {
        d = DIAG_BAD_IMAGE;
    } else if (err == ESP_ERR_INVALID_ARG) {
        d = DIAG_CONFIG;
    } else if (err != ESP_OK || res.status == 0) {
        d = DIAG_CONNECT;
    } else if (res.status != 200 && res.status != 204 && res.status != 304) {
        d = diag_from_http(res.status);
        snprintf(detail, sizeof detail, "HTTP %d", res.status);
    }
    if (d != DIAG_NONE) {
        if (!detail[0]) {
            snprintf(detail, sizeof detail, "0x%x", (unsigned)err);
        }
        enter_deep_sleep(fail_with(panel, d, detail, key_wake));
    }

    if (res.status == 200) {
        screen_orient_picture(panel);
        epaper_display(panel);
        epaper_enter_deepsleep();
        storage_set_etag(res.etag);  // only once the image is really on the panel
    }
    storage_set_failures(0);
    storage_set_diag(DIAG_NONE);

    // Current UTC: the system clock if set, otherwise the server's clock plus elapsed time.
    time_t now = 0, wake = 0;
    bool have_wake = sleep_parse_utc(res.next_wake, &wake);
    if (clock_is_set()) {
        now = time(NULL);
    } else if (sleep_parse_utc(res.server_time, &now)) {
        now += (time_t)((esp_timer_get_time() - fetched_us) / 1000000);
        struct timeval tv = {.tv_sec = now};
        settimeofday(&tv, NULL);
        pcf85063_write_time(now);
    } else {
        have_wake = false;
    }
    sleep_s = have_wake ? sleep_seconds_until(now, wake) : CONFIG_ATCHOU_FALLBACK_SLEEP_SECONDS;
    enter_deep_sleep(sleep_s);
}
