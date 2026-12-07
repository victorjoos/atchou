#pragma once

#include <stdint.h>

// Draw the setup screen (Wi-Fi name, password, address and a join QR code) into `buf`.
void screen_render_setup(uint8_t *buf, const char *ap_ssid, const char *ap_pass);

// Draw a full-screen French message (title + up to 3 body lines) into `buf`.
void screen_render_message(uint8_t *buf, const char *title, const char *l1, const char *l2,
                           const char *l3);

// Turns a finished panel buffer by 180° when CONFIG_ATCHOU_SCREEN_ROTATE_180 is set. Screens drawn
// here are already turned pixel by pixel; call this only on pictures received from the server.
void screen_orient_picture(uint8_t *buf);

// Failure screen: title, up to 4 body lines and a small technical footer.
void screen_render_diag(uint8_t *buf, const char *title, const char *const lines[4],
                        const char *footer);
