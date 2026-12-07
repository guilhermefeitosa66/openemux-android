/*  RetroArch - A frontend for libretro.
 *  Copyright (C) 2014-2017 - Jean-André Santoni
 *  Copyright (C) 2015-2018 - Andre Leiradella
 *  Copyright (C) 2018-2020 - natinusala
 *
 *  RetroArch is free software: you can redistribute it and/or modify it under the terms
 *  of the GNU General Public License as published by the Free Software Found-
 *  ation, either version 3 of the License, or (at your option) any later version.
 *
 *  RetroArch is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 *  without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR
 *  PURPOSE.  See the GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License along with RetroArch.
 *  If not, see <http://www.gnu.org/licenses/>.
 */

#include "../gfx_display.h"
#include "../gfx_widgets.h"

#include "../../cheevos/cheevos.h"
#include <queues/mpsc_stack.h>
#include <string/stdstring.h>

#define CHEEVO_NOTIFICATION_DURATION      4000

#define CHEEVO_QUEUE_SIZE 8

/* Lines a block of the popup may wrap to (the header, the achievement's
 * title, its description); past that it ends with an ellipsis. A narrow
 * screen - a phone in portrait - wraps instead of running off the edge. */
#define CHEEVO_POPUP_MAX_LINES 2
#define CHEEVO_POPUP_ELLIPSIS  "..."

static mpsc_stack_t gfx_widget_achievement_pending;
/* Set from any thread: the owner rereads the appearance settings */
static retro_atomic_int_t gfx_widget_achievement_appearance_dirty;

typedef struct cheevo_popup
{
   char* title;
   char* subtitle;
   char* description; /* NULL or empty: no third block */
   char* badge_name;
   gfx_surface_t *badge;
   /* Laid out in _start for the screen the popup shows on: every
    * block's lines, one after another, separated by '\n' */
   char* lines;
   unsigned title_lines;
   unsigned subtitle_lines;
   unsigned line_count;
} cheevo_popup;

enum
{
   ANCHOR_LEFT = 0,
   ANCHOR_CENTER,
   ANCHOR_RIGHT
};

enum
{
   ANCHOR_TOP = 0,
   ANCHOR_BOTTOM
};

/* An unlock crossing from the cheevos thread to the draw thread:
 * the producer builds the whole node - its strings owned by the
 * node - and pushes it onto the lock-free MPSC stack below; the
 * draw thread's iterate drains the stack in arrival order into the
 * ring, which from then on is draw-thread-only state, plain
 * fields, no lock anywhere. Starting the slide-in animation happens
 * at drain time too, on the draw thread, which is the only thread
 * animation state may be touched from. */
struct cheevo_popup_msg
{
   mpsc_stack_node_t link; /* first: the stack's, from push to drain */
   char *title;
   char *subtitle;
   char *description;
   char *badge_name;
   gfx_surface_t *badge;
};

struct gfx_widget_achievement_popup_state
{
   cheevo_popup queue[CHEEVO_QUEUE_SIZE]; /* ptr alignment */
   const dispgfx_widget_t* dispwidget_ptr;
   int queue_read_index;
   int queue_write_index;
   unsigned width;         /* Width of popup (in pixels), set in _start (length of strings) */
   unsigned height;        /* Height of popup (in pixels), set in _start (a line height per text line plus two, at least 4) */
   unsigned badge_size;    /* Side of the badge square (in pixels), set in _start (4 x line height) */
   float timer;            /* For delay of CHEEVO_NOTIFICATION_DURATION before starting _fold */
   float unfold;           /* Progress of unfolding animation, changes in _unfold and _fold */
   float slide_h;          /* Progress of horizontal sliding animation, changes in _unfold and _fold (stay centered) */
   float slide_v;          /* Progress of vertical sliding animation, changes in _start and _dismiss (slide on/off screen) */

   /* Values copied from user config in _start to prevent accessing every _frame */
   float target_h;         /* Horizontal sliding target, 0.0 to 0.5, convert to screen-space before use */
   float target_v;         /* Vertical sliding target, 0.0 to 0.5, convert to screen-space before use */
   uint8_t anchor_h;       /* Horizontal anchor */
   uint8_t anchor_v;       /* Vertical anchor */
   bool padding_auto;      /* Should we use target h/v or grab pixel values from p_dispwidget? */
};

typedef struct gfx_widget_achievement_popup_state gfx_widget_achievement_popup_state_t;

static gfx_widget_achievement_popup_state_t p_w_achievement_popup_st;

/* Forward declarations */
static void gfx_widget_achievement_popup_start(
   gfx_widget_achievement_popup_state_t* state);
static void gfx_widget_achievement_popup_free_current(
   gfx_widget_achievement_popup_state_t* state);

static bool gfx_widget_achievement_popup_init(gfx_display_t* p_disp,
   gfx_animation_t* p_anim, bool video_is_threaded, bool fullscreen)
{
   gfx_widget_achievement_popup_state_t* state = &p_w_achievement_popup_st;
   memset(state, 0, sizeof(*state));
   state->dispwidget_ptr = (const dispgfx_widget_t*)
      dispwidget_get_ptr();

   state->queue_read_index = -1;
   mpsc_stack_init(&gfx_widget_achievement_pending);

   return true;
}

static void gfx_widget_achievement_popup_drain_free(void)
{
   mpsc_stack_node_t *link =
         mpsc_stack_drain(&gfx_widget_achievement_pending);
   while (link)
   {
      struct cheevo_popup_msg *node = (struct cheevo_popup_msg *)link;
      link = link->next;
      free(node->title);
      free(node->subtitle);
      free(node->description);
      free(node->badge_name);
      gfx_surface_free(node->badge);
      free(node);
   }
}

static void gfx_widget_achievement_popup_free_all(gfx_widget_achievement_popup_state_t* state)
{
   gfx_widget_achievement_popup_drain_free();
   if (state->queue_read_index >= 0)
   {
      while (state->queue[state->queue_read_index].title)
         gfx_widget_achievement_popup_free_current(state);
   }
}

static void gfx_widget_achievement_popup_free(void)
{
   gfx_widget_achievement_popup_state_t* state = &p_w_achievement_popup_st;

   gfx_widget_achievement_popup_free_all(state);

   state->dispwidget_ptr = NULL;
}

static void gfx_widget_achievement_popup_context_destroy(void)
{
   gfx_widget_achievement_popup_state_t* state = &p_w_achievement_popup_st;

   gfx_widget_achievement_popup_free_all(state);
}

/* Width of @len bytes of @text in the popup's font */
static unsigned gfx_widget_achievement_popup_measure(void *font,
      const char *text, size_t len)
{
   int width = len ? font_driver_get_message_width(font, text, len, 1.0f) : 0;
   return width > 0 ? (unsigned)width : 0;
}

/* The next UTF-8 character after @p (or @p itself at the end) */
static const char *gfx_widget_achievement_popup_next_char(const char *p)
{
   if (!*p)
      return p;
   p++;
   while ((*p & 0xC0) == 0x80)
      p++;
   return p;
}

/* Appends @n bytes of @src to @dst (@len bytes used, @size in all) */
static size_t gfx_widget_achievement_popup_append(char *dst, size_t len,
      size_t size, const char *src, size_t n)
{
   if (len + n + 1 > size)
      n = (len + 1 < size) ? size - len - 1 : 0;
   memcpy(dst + len, src, n);
   dst[len + n] = '\0';
   return len + n;
}

/* Greedy word wrap of @src to @max_width pixels in at most
 * @max_lines lines, appended to @dst after a '\n' when @dst is not
 * empty. A last line that cannot hold the rest ends with an
 * ellipsis, and a word wider than a whole line is cut between
 * characters. Returns the lines written; @widest grows to the
 * widest of them. */
static unsigned gfx_widget_achievement_popup_wrap(void *font,
      const char *src, unsigned max_width, unsigned max_lines,
      char *dst, size_t *dst_len, size_t dst_size, unsigned *widest)
{
   unsigned lines      = 0;
   const char *p       = src;
   unsigned ellipsis_w = gfx_widget_achievement_popup_measure(font,
         CHEEVO_POPUP_ELLIPSIS, STRLEN_CONST(CHEEVO_POPUP_ELLIPSIS));

   if (!p)
      return 0;

   while (*p == ' ' || *p == '\n')
      p++;

   while (*p && lines < max_lines)
   {
      unsigned width;
      const char *rest;
      const char *fit  = NULL;
      const char *word = p;
      bool truncated   = false;

      /* The longest run of whole words that fits */
      for (;;)
      {
         const char *end = word;
         while (*end && *end != ' ' && *end != '\n')
            end++;
         if (gfx_widget_achievement_popup_measure(font, p,
                  (size_t)(end - p)) > max_width)
            break;
         fit = end;
         if (*end != ' ')
            break;
         word = end + 1;
      }

      /* Not even the first word fits: cut it between characters */
      if (!fit)
      {
         const char *c = gfx_widget_achievement_popup_next_char(p);
         fit           = c;
         while (*c && *c != ' ' && *c != '\n')
         {
            c = gfx_widget_achievement_popup_next_char(c);
            if (gfx_widget_achievement_popup_measure(font, p,
                     (size_t)(c - p)) > max_width)
               break;
            fit = c;
         }
      }

      rest = fit;
      while (*rest == ' ')
         rest++;
      if (*rest == '\n')
         rest++;

      /* The last line, with text left over: room for the ellipsis */
      if (lines + 1 == max_lines && *rest)
      {
         truncated = true;
         while (fit > p && gfx_widget_achievement_popup_measure(font, p,
                  (size_t)(fit - p)) + ellipsis_w > max_width)
         {
            const char *prev = fit - 1;
            while (prev > p && (*prev & 0xC0) == 0x80)
               prev--;
            fit = prev;
         }
         while (fit > p && fit[-1] == ' ')
            fit--;
      }

      if (*dst_len)
         *dst_len = gfx_widget_achievement_popup_append(dst, *dst_len,
               dst_size, "\n", 1);
      *dst_len = gfx_widget_achievement_popup_append(dst, *dst_len,
            dst_size, p, (size_t)(fit - p));
      if (truncated)
         *dst_len = gfx_widget_achievement_popup_append(dst, *dst_len,
               dst_size, CHEEVO_POPUP_ELLIPSIS,
               STRLEN_CONST(CHEEVO_POPUP_ELLIPSIS));

      width = gfx_widget_achievement_popup_measure(font, p,
            (size_t)(fit - p)) + (truncated ? ellipsis_w : 0);
      if (width > *widest)
         *widest = width;
      lines++;
      p = rest;
   }

   return lines;
}

/* Lays the popup at the read index out for the screen it shows on:
 * the text wraps to what the screen leaves beside the badge, and the
 * popup grows a line height per text line. */
static void gfx_widget_achievement_popup_layout(
   gfx_widget_achievement_popup_state_t* state)
{
   const dispgfx_widget_t* p_dispwidget = (const dispgfx_widget_t*)
      state->dispwidget_ptr;
   cheevo_popup *popup  = &state->queue[state->queue_read_index];
   void *font           = p_dispwidget->gfx_widget_fonts.regular.font;
   float line_height    = p_dispwidget->gfx_widget_fonts.regular.line_height;
   unsigned padding     = p_dispwidget->simple_widget_padding;
   unsigned screen_w    = VIDEO_SCALE_W(p_dispwidget->last_video_dims);
   unsigned widest      = 0;
   unsigned lines       = 0;
   unsigned screen_padding;
   unsigned margin;
   unsigned max_width;
   size_t len           = 0;
   size_t size;

   state->badge_size    = line_height * 4.0f;

   screen_padding       = state->padding_auto
         ? p_dispwidget->msg_queue_rect_start_x
         : (unsigned)(state->target_h * screen_w);
   margin               = state->badge_size + 2 * screen_padding
         + 2 * padding;
   /* A screen too narrow even for the badge still gets some text */
   max_width            = (screen_w > margin + screen_w / 4)
         ? screen_w - margin
         : screen_w / 4;

   /* Each line adds at most a '\n' and an ellipsis to the source */
   size                 = strlen(popup->title) + strlen(popup->subtitle)
         + (popup->description ? strlen(popup->description) : 0)
         + 3 * CHEEVO_POPUP_MAX_LINES
            * (STRLEN_CONST(CHEEVO_POPUP_ELLIPSIS) + 1) + 1;

   free(popup->lines);
   popup->title_lines    = 0;
   popup->subtitle_lines = 0;
   popup->line_count     = 0;

   if ((popup->lines = (char*)malloc(size)))
   {
      popup->lines[0]       = '\0';
      popup->title_lines    = gfx_widget_achievement_popup_wrap(font,
            popup->title, max_width, CHEEVO_POPUP_MAX_LINES,
            popup->lines, &len, size, &widest);
      popup->subtitle_lines = gfx_widget_achievement_popup_wrap(font,
            popup->subtitle, max_width, CHEEVO_POPUP_MAX_LINES,
            popup->lines, &len, size, &widest);
      popup->line_count     = popup->title_lines + popup->subtitle_lines
            + gfx_widget_achievement_popup_wrap(font,
                  popup->description, max_width, CHEEVO_POPUP_MAX_LINES,
                  popup->lines, &len, size, &widest);
   }

   /* One blank line above and below the text, as many lines as the
    * text between them, never less than the four of the badge */
   lines         = popup->line_count + 2;
   if (lines < 4)
      lines      = 4;
   state->height = line_height * lines;
   state->width  = widest + padding * 2;}

/* Draws the popup's lines: the header faint, the achievement's title
 * bright, its description faint */
static void gfx_widget_achievement_popup_draw_lines(
   const dispgfx_widget_t* p_dispwidget, const cheevo_popup *popup,
   float x, float y, unsigned video_dims)
{
   gfx_widget_font_data_t *font = (gfx_widget_font_data_t*)
      &p_dispwidget->gfx_widget_fonts.regular;
   const char *p                = popup->lines;
   unsigned i;

   for (i = 0; p && *p && i < popup->line_count; i++)
   {
      char line[512];
      const char *end = strchr(p, '\n');
      size_t n        = end ? (size_t)(end - p) : strlen(p);
      uint32_t color  = (i >= popup->title_lines
            && i < popup->title_lines + popup->subtitle_lines)
         ? TEXT_COLOR_INFO
         : TEXT_COLOR_FAINT;

      if (n >= sizeof(line))
         n = sizeof(line) - 1;
      memcpy(line, p, n);
      line[n] = '\0';

      gfx_widgets_draw_text(font, line, x,
            y + font->line_height * (i + 1) + font->line_ascender,
            video_dims, color, TEXT_ALIGN_LEFT, true);

      p = end ? end + 1 : p + n;
   }
}

static void gfx_widget_achievement_popup_frame(void* data, void* userdata)
{
   gfx_widget_achievement_popup_state_t* state = &p_w_achievement_popup_st;

   /* if there's nothing in the queue, just bail */
   if (state->queue_read_index < 0
      || !state->queue[state->queue_read_index].title)
      return;

   {
      float pure_white[16] = {
         1.00, 1.00, 1.00, 1.00,
         1.00, 1.00, 1.00, 1.00,
         1.00, 1.00, 1.00, 1.00,
         1.00, 1.00, 1.00, 1.00,
      };
      const video_frame_info_t* video_info = (const video_frame_info_t*)data;
      const unsigned video_width           = VIDEO_SCALE_W(video_info->dims);
      const unsigned video_height          = VIDEO_SCALE_H(video_info->dims);
      gfx_display_t* p_disp                = (gfx_display_t*)video_info->disp_userdata;
      gfx_display_ctx_driver_t* dispctx    = p_disp->dispctx;
      dispgfx_widget_t* p_dispwidget       = (dispgfx_widget_t*)userdata;

      unsigned screen_padding_x   = 0;
      unsigned screen_padding_y   = 0;
      int screen_pos_x            = 0;
      int screen_pos_y            = 0;
      /* Slight additional offset for title/subtitle while unfolding */
      unsigned text_unfold_offset = ((1.0f - state->unfold) * state->width) * 0.5;
      /* Whether gfx scissoring should occur, partially hiding popup */
      bool is_folding             = fabs(state->unfold - 1.0f) > 0.01;

      /* Calculate padding in screen space */
      if (state->padding_auto)
      {
         screen_padding_x = p_dispwidget->msg_queue_rect_start_x;
         screen_padding_y = screen_padding_x;
      }
      else
      {
         screen_padding_x = state->target_h * video_width;
         screen_padding_y = state->target_v * video_height;
      }

      /* Initial horizontal position, then apply animated offset */
      switch (state->anchor_h)
      {
         case ANCHOR_LEFT:
            screen_pos_x = screen_padding_x;
            break;
         case ANCHOR_CENTER:
            screen_pos_x = (video_width - state->badge_size) * 0.5;
            screen_pos_x -= (state->width / 2.0f) * state->slide_h;
            break;
         case ANCHOR_RIGHT:
            screen_pos_x = video_width - state->badge_size - screen_padding_x;
            screen_pos_x -= state->width * state->slide_h;
            break;
      }

      /* Initial vertical position (off-screen), then apply animated offset */
      switch (state->anchor_v)
      {
         case ANCHOR_TOP:
            screen_pos_y  = -(state->height);
            screen_pos_y += (screen_padding_y + state->height) * state->slide_v;
            break;
         case ANCHOR_BOTTOM:
            screen_pos_y  = video_height;
            screen_pos_y -= (screen_padding_y + state->height) * state->slide_v;
            break;
      }

      gfx_display_set_alpha(p_dispwidget->backdrop_orig, DEFAULT_BACKDROP);
      gfx_display_set_alpha(pure_white, 1.0f);

      /* Badge wasn't ready. See if it's become available */
      if (!state->queue[state->queue_read_index].badge &&
         state->queue[state->queue_read_index].badge_name)
      {
         state->queue[state->queue_read_index].badge =
            rcheevos_get_badge_texture(state->queue[state->queue_read_index].badge_name, false, false);
      }

      /* Default Badge */
      if (!state->queue[state->queue_read_index].badge)
      {
         /* Backdrop */
         gfx_display_draw_quad(
            p_disp,
            video_info->userdata,
            VIDEO_SCALE_PACK(video_width, video_height),
            screen_pos_x,
            screen_pos_y,
            VIDEO_SCALE_PACK(state->badge_size, state->height),
            VIDEO_SCALE_PACK(video_width, video_height),
            p_dispwidget->backdrop_orig,
            NULL);

         /* Icon */
         if (GFX_SURFACE_HANDLE(p_dispwidget->gfx_widgets_icons_textures[MENU_WIDGETS_ICON_ACHIEVEMENT]))
         {
            gfx_display_blend_begin(dispctx, video_info->userdata);

            gfx_widgets_draw_icon(
               video_info->userdata,
               p_disp,
               VIDEO_SCALE_PACK(video_width, video_height),
               VIDEO_SCALE_PACK(state->badge_size, state->badge_size),
               GFX_SURFACE_HANDLE(p_dispwidget->gfx_widgets_icons_textures[
                  MENU_WIDGETS_ICON_ACHIEVEMENT]),
               screen_pos_x,
               screen_pos_y + (state->height - state->badge_size) / 2,
               0.0f, /* rad */
               1.0f, /* cos(rad)   = cos(0)  = 1.0f */
               0.0f, /* sine(rad)  = sine(0) = 0.0f */
               pure_white);

            gfx_display_blend_end(dispctx, video_info->userdata);
         }
      }
      /* Badge */
      else
      {
         /* Backdrop */
         gfx_display_draw_quad(
            p_disp,
            video_info->userdata,
            VIDEO_SCALE_PACK(video_width, video_height),
            screen_pos_x,
            screen_pos_y,
            VIDEO_SCALE_PACK(state->badge_size, state->height),
            VIDEO_SCALE_PACK(video_width, video_height),
            p_dispwidget->backdrop_orig,
            NULL);

         gfx_display_blend_begin(dispctx, video_info->userdata);

         gfx_widgets_draw_icon(
            video_info->userdata,
            p_disp,
            VIDEO_SCALE_PACK(video_width, video_height),
            VIDEO_SCALE_PACK(state->badge_size, state->badge_size),
            GFX_SURFACE_HANDLE(state->queue[state->queue_read_index].badge),
            screen_pos_x,
            screen_pos_y + (state->height - state->badge_size) / 2,
            0.0f, /* rad */
            1.0f, /* cos(rad)   = cos(0)  = 1.0f */
            0.0f, /* sine(rad)  = sine(0) = 0.0f */
            pure_white);

         gfx_display_blend_end(dispctx, video_info->userdata);
      }

      if (is_folding)
      {
         gfx_display_scissor_begin(
            p_disp,
            video_info->userdata,
            VIDEO_SCALE_PACK(video_width, video_height),
            screen_pos_x + state->badge_size,
            screen_pos_y,
            VIDEO_SCALE_PACK(
                  (unsigned)((float)(state->width) * state->unfold),
                  state->height));
      }

      /* Backdrop */
      gfx_display_draw_quad(
         p_disp,
         video_info->userdata,
         VIDEO_SCALE_PACK(video_width, video_height),
         screen_pos_x + state->badge_size,
         screen_pos_y,
         VIDEO_SCALE_PACK(state->width, state->height),
         VIDEO_SCALE_PACK(video_width, video_height),
         p_dispwidget->backdrop_orig,
         NULL);

      /* Header, title and description, each wrapped to the screen */
      gfx_widget_achievement_popup_draw_lines(p_dispwidget,
         &state->queue[state->queue_read_index],
         screen_pos_x + state->badge_size - text_unfold_offset
         + p_dispwidget->simple_widget_padding,
         screen_pos_y,
         VIDEO_SCALE_PACK(video_width, video_height));

      if (is_folding)
      {
         gfx_widgets_flush_text(VIDEO_SCALE_PACK(video_width, video_height),
            &p_dispwidget->gfx_widget_fonts.regular);

         if (dispctx && dispctx->scissor_end)
            dispctx->scissor_end(video_info->userdata,
               VIDEO_SCALE_PACK(video_width, video_height));
      }
   }

}

static void gfx_widget_achievement_popup_free_current(
   gfx_widget_achievement_popup_state_t* state)
{
   if (state->queue[state->queue_read_index].title)
   {
      free(state->queue[state->queue_read_index].title);
      state->queue[state->queue_read_index].title = NULL;
   }

   if (state->queue[state->queue_read_index].subtitle)
   {
      free(state->queue[state->queue_read_index].subtitle);
      state->queue[state->queue_read_index].subtitle = NULL;
   }

   if (state->queue[state->queue_read_index].description)
   {
      free(state->queue[state->queue_read_index].description);
      state->queue[state->queue_read_index].description = NULL;
   }

   if (state->queue[state->queue_read_index].lines)
   {
      free(state->queue[state->queue_read_index].lines);
      state->queue[state->queue_read_index].lines = NULL;
   }

   if (state->queue[state->queue_read_index].badge_name)
   {
      free(state->queue[state->queue_read_index].badge_name);
      state->queue[state->queue_read_index].badge_name = NULL;
   }

   gfx_surface_free(state->queue[state->queue_read_index].badge);
   state->queue[state->queue_read_index].badge = NULL;

   state->queue_read_index = (state->queue_read_index + 1) % ARRAY_SIZE(state->queue);
}

static void gfx_widget_achievement_popup_next(void* userdata)
{
   gfx_widget_achievement_popup_state_t* state = &p_w_achievement_popup_st;


   if (state->queue_read_index >= 0)
   {
      if (state->queue[state->queue_read_index].title)
         gfx_widget_achievement_popup_free_current(state);

      /* start the next popup (if present) */
      if (state->queue[state->queue_read_index].title)
         gfx_widget_achievement_popup_start(state);
   }

}

static void gfx_widget_achievement_popup_dismiss(void* userdata)
{
   gfx_animation_ctx_entry_t entry;
   gfx_widget_achievement_popup_state_t* state = &p_w_achievement_popup_st;
   const dispgfx_widget_t* p_dispwidget = (const dispgfx_widget_t*)
      state->dispwidget_ptr;

   /* Slide off-screen */
   entry.cb             = gfx_widget_achievement_popup_next;
   entry.duration       = MSG_QUEUE_ANIMATION_DURATION;
   entry.easing_enum    = EASING_OUT_QUAD;
   entry.subject        = &state->slide_v;
   entry.tag            = p_dispwidget->gfx_widgets_generic_tag;
   entry.target_value   = 0.0f;
   entry.userdata       = NULL;

   gfx_animation_push_widget(&entry);
}

static void gfx_widget_achievement_popup_fold(void* userdata)
{
   gfx_animation_ctx_entry_t anim_fold;
   gfx_animation_ctx_entry_t anim_slide;
   gfx_widget_achievement_popup_state_t* state = &p_w_achievement_popup_st;
   const dispgfx_widget_t* p_dispwidget = (const dispgfx_widget_t*)
      state->dispwidget_ptr;

   /* Fold */
   anim_fold.cb           = gfx_widget_achievement_popup_dismiss;
   anim_fold.duration     = MSG_QUEUE_ANIMATION_DURATION;
   anim_fold.easing_enum  = EASING_OUT_QUAD;
   anim_fold.subject      = &state->unfold;
   anim_fold.tag          = p_dispwidget->gfx_widgets_generic_tag;
   anim_fold.target_value = 0.0f;
   anim_fold.userdata     = NULL;

   gfx_animation_push_widget(&anim_fold);

   /* Slide horizontal (if required) */
   if (state->anchor_h != ANCHOR_LEFT)
   {
      anim_slide.cb           = NULL;
      anim_slide.duration     = MSG_QUEUE_ANIMATION_DURATION;
      anim_slide.easing_enum  = EASING_OUT_QUAD;
      anim_slide.subject      = &state->slide_h;
      anim_slide.tag          = p_dispwidget->gfx_widgets_generic_tag;
      anim_slide.target_value = 0.0f;
      anim_slide.userdata     = NULL;

      gfx_animation_push_widget(&anim_slide);
   }
}

static void gfx_widget_achievement_popup_unfold(void* userdata)
{
   gfx_timer_ctx_entry_t timer;
   gfx_animation_ctx_entry_t anim_unfold;
   gfx_animation_ctx_entry_t anim_slide;
   gfx_widget_achievement_popup_state_t* state = &p_w_achievement_popup_st;
   const dispgfx_widget_t* p_dispwidget = (const dispgfx_widget_t*)
      state->dispwidget_ptr;

   /* Unfold */
   anim_unfold.cb           = NULL;
   anim_unfold.duration     = MSG_QUEUE_ANIMATION_DURATION;
   anim_unfold.easing_enum  = EASING_OUT_QUAD;
   anim_unfold.subject      = &state->unfold;
   anim_unfold.tag          = p_dispwidget->gfx_widgets_generic_tag;
   anim_unfold.target_value = 1.0f;
   anim_unfold.userdata     = NULL;

   gfx_animation_push_widget(&anim_unfold);

   /* Slide horizontal (if required) */
   if (state->anchor_h != ANCHOR_LEFT)
   {
      anim_slide.cb           = NULL;
      anim_slide.duration     = MSG_QUEUE_ANIMATION_DURATION;
      anim_slide.easing_enum  = EASING_OUT_QUAD;
      anim_slide.subject      = &state->slide_h;
      anim_slide.tag          = p_dispwidget->gfx_widgets_generic_tag;
      anim_slide.target_value = 1.0f;
      anim_slide.userdata     = NULL;

      gfx_animation_push_widget(&anim_slide);
   }

   /* Wait before folding */
   timer.cb       = gfx_widget_achievement_popup_fold;
   timer.duration = MSG_QUEUE_ANIMATION_DURATION + CHEEVO_NOTIFICATION_DURATION;
   timer.userdata = NULL;

   gfx_animation_timer_start_widget(&state->timer, &timer);
}

static void gfx_widgets_update_cheevos_appearance_state(void)
{
   gfx_widget_achievement_popup_state_t* state = &p_w_achievement_popup_st;
   const settings_t* settings = config_get_ptr();
   const float target_h = settings->floats.cheevos_appearance_padding_h;
   const float target_v = settings->floats.cheevos_appearance_padding_v;
   const bool autopadding = settings->bools.cheevos_appearance_padding_auto;
   const unsigned anchor = settings->uints.cheevos_appearance_anchor;

   state->target_h = target_h;
   state->target_v = target_v;
   state->padding_auto = autopadding;

   if (anchor == CHEEVOS_APPEARANCE_ANCHOR_TOPCENTER ||
      anchor == CHEEVOS_APPEARANCE_ANCHOR_BOTTOMCENTER)
      state->anchor_h = ANCHOR_CENTER;
   else if (anchor == CHEEVOS_APPEARANCE_ANCHOR_TOPRIGHT ||
      anchor == CHEEVOS_APPEARANCE_ANCHOR_BOTTOMRIGHT)
      state->anchor_h = ANCHOR_RIGHT;
   else
      state->anchor_h = ANCHOR_LEFT;

   if (anchor == CHEEVOS_APPEARANCE_ANCHOR_BOTTOMLEFT ||
      anchor == CHEEVOS_APPEARANCE_ANCHOR_BOTTOMCENTER ||
      anchor == CHEEVOS_APPEARANCE_ANCHOR_BOTTOMRIGHT)
      state->anchor_v = ANCHOR_BOTTOM;
   else
      state->anchor_v = ANCHOR_TOP;
}

void gfx_widgets_update_cheevos_appearance(void)
{
   retro_atomic_store_release_int(
         &gfx_widget_achievement_appearance_dirty, 1);
}

static void gfx_widget_achievement_popup_start(
   gfx_widget_achievement_popup_state_t* state)
{
   gfx_animation_ctx_entry_t anim_slide;
   const dispgfx_widget_t* p_dispwidget = (const dispgfx_widget_t*)
      state->dispwidget_ptr;

   /* Store settings to prevent lookup every _frame (the layout reads
    * the padding) */
   retro_atomic_store_relaxed_int(
         &gfx_widget_achievement_appearance_dirty, 0);
   gfx_widgets_update_cheevos_appearance_state();

   gfx_widget_achievement_popup_layout(state);

   state->unfold = 0.0f;
   state->slide_h = 0.0f;
   state->slide_v = 0.0f;


   /* Slide vertical onto screen */
   anim_slide.cb = gfx_widget_achievement_popup_unfold;
   anim_slide.duration = MSG_QUEUE_ANIMATION_DURATION;
   anim_slide.easing_enum = EASING_OUT_QUAD;
   anim_slide.subject = &state->slide_v;
   anim_slide.tag = p_dispwidget->gfx_widgets_generic_tag;
   anim_slide.target_value = 1.0f;
   anim_slide.userdata = NULL;

   gfx_animation_push_widget(&anim_slide);
}

static void gfx_widgets_push_achievement_state(const char* title, const char* subtitle,
      const char* description, const char* badge)
{
   struct cheevo_popup_msg *node;

   gfx_surface_t *badge_s = rcheevos_get_badge_texture(badge, false, true);

   if (!(node = (struct cheevo_popup_msg *)malloc(sizeof(*node))))
   {
      gfx_surface_free(badge_s);
      return;
   }
   node->title      = strdup(title);
   node->subtitle   = strdup(subtitle);
   node->description = (description && *description) ? strdup(description) : NULL;
   node->badge      = badge_s;
   node->badge_name = badge_s ? NULL : strdup(badge);

   mpsc_stack_push(&gfx_widget_achievement_pending, &node->link);
}

/* No widget-state lock around the push: it touches only the popup's
 * own MPSC stack, and everything ring- or animation-shaped happens
 * at drain time in the iterate, on the draw thread. */
void gfx_widgets_push_achievement(const char* title, const char* subtitle,
      const char* description, const char* badge)
{
   gfx_widgets_push_achievement_state(title, subtitle, description, badge);
}

/* Draw-thread drain: arrival order, ring append, and the slide-in
 * start for a ring that was empty - the one thread animation state
 * may be touched from. */
static void gfx_widget_achievement_popup_iterate(void *user_data,
      unsigned dims, bool fullscreen,
      const char *dir_assets, char *font_path, bool is_threaded)
{
   gfx_widget_achievement_popup_state_t *state = &p_w_achievement_popup_st;
   mpsc_stack_node_t *link =
         mpsc_stack_reverse(mpsc_stack_drain(&gfx_widget_achievement_pending));

   if (     retro_atomic_load_relaxed_int(
               &gfx_widget_achievement_appearance_dirty)
         && retro_atomic_cas_int(
               &gfx_widget_achievement_appearance_dirty, 1, 0))
      gfx_widgets_update_cheevos_appearance_state();

   while (link)
   {
      struct cheevo_popup_msg *node = (struct cheevo_popup_msg *)link;
      int start_notification = 1;
      link = link->next;

      if (state->queue_read_index < 0)
      {
         memset(&state->queue, 0, sizeof(state->queue));
         state->queue_read_index = 0;
      }

      if (state->queue_write_index == state->queue_read_index)
      {
         if (state->queue[state->queue_write_index].title)
         {
            /* ring full: this popup is dropped whole */
            free(node->title);
            free(node->subtitle);
            free(node->description);
            free(node->badge_name);
            gfx_surface_free(node->badge);
            free(node);
            continue;
         }
      }
      else
         start_notification = 0; /* one is already being displayed */

      state->queue[state->queue_write_index].badge       = node->badge;
      state->queue[state->queue_write_index].title       = node->title;
      state->queue[state->queue_write_index].subtitle    = node->subtitle;
      state->queue[state->queue_write_index].description = node->description;
      state->queue[state->queue_write_index].lines       = NULL;
      state->queue[state->queue_write_index].badge_name  = node->badge_name;
      free(node);

      state->queue_write_index =
            (state->queue_write_index + 1) % ARRAY_SIZE(state->queue);

      if (start_notification)
         gfx_widget_achievement_popup_start(state);
   }
}

static bool gfx_widget_achievement_popup_visible(void)
{
   gfx_widget_achievement_popup_state_t *state = &p_w_achievement_popup_st;
   return state->queue_read_index >= 0
      && state->queue[state->queue_read_index].title;
}

const gfx_widget_t gfx_widget_achievement_popup = {
   &gfx_widget_achievement_popup_init,
   &gfx_widget_achievement_popup_free,
   NULL, /* context_reset*/
   &gfx_widget_achievement_popup_context_destroy,
   NULL, /* layout */
   &gfx_widget_achievement_popup_iterate,
   &gfx_widget_achievement_popup_frame,
   &gfx_widget_achievement_popup_visible
};
