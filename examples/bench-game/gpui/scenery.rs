//! The forest, painted with GPUI quads in the same order and from the same
//! shapes as Solfege's `Scenery.scala`. Solfege draws its shapes with its own
//! shader (soft edges, glows); here a glow is a translucent disc, so the
//! picture is close but not identical. This part is timed separately from the
//! UI (see `world_ns` in the output).

use std::sync::OnceLock;

use gpui::{Bounds, Pixels, Window, fill, point, px, rgba, size};

use crate::{game::Game, sim};

struct Fixed {
    ground: Vec<(f32, f32, f32, u32)>,
    tufts: Vec<(f32, f32)>,
    trees: Vec<(f32, f32, f32)>,
}

fn fixed() -> &'static Fixed {
    static FIXED: OnceLock<Fixed> = OnceLock::new();
    FIXED.get_or_init(|| {
        let mut seed: i32 = 20261223;
        let mut dice = |n: i32| -> i32 {
            seed = seed.wrapping_mul(1103515245).wrapping_add(12345);
            (((seed as u32) >> 8) as i32 & 0x7fffff) % n
        };
        let far = |x: f32, y: f32, r: f32| {
            let dx = x - sim::FIRE_X;
            let dy = y - sim::FIRE_Y;
            dx * dx + dy * dy > r * r
        };
        let ground = (0..70)
            .map(|_| {
                let x = dice(1700) as f32 - 50.0;
                let y = dice(1100) as f32 - 50.0;
                let r = 90.0 + dice(130) as f32;
                let c = if dice(2) == 0 { 0x13251fd0 } else { 0x18302490 };
                (x, y, r, c)
            })
            .collect();
        let tufts = (0..220)
            .map(|_| (dice(1600) as f32, dice(1000) as f32))
            .filter(|&(x, y)| far(x, y, 80.0))
            .collect();
        let mut trees: Vec<(f32, f32, f32)> = (0..46)
            .map(|_| (dice(1600) as f32, dice(1040) as f32, 34.0 + dice(26) as f32))
            .filter(|&(x, y, _)| far(x, y, 270.0))
            .collect();
        trees.sort_by(|a, b| a.1.partial_cmp(&b.1).unwrap());
        Fixed { ground, tufts, trees }
    })
}

fn wave(t: i32, period: i32) -> f32 {
    let p = (t % period) as f32 / period as f32 * 2.0;
    let v = if p < 1.0 { p } else { 2.0 - p };
    v * v * (3.0 - 2.0 * v)
}

struct Pen<'a> {
    window: &'a mut Window,
    origin: (f32, f32),
}

impl Pen<'_> {
    /// Solfege's `Canvas.shape`: centered at (x, y), half extents, corner radius.
    fn shape(&mut self, x: f32, y: f32, hw: f32, hh: f32, round: f32, rgba_: u32) {
        if hw <= 0.0 || hh <= 0.0 {
            return;
        }
        let b = Bounds::new(
            point(px(self.origin.0 + x - hw), px(self.origin.1 + y - hh)),
            size(px(hw * 2.0), px(hh * 2.0)),
        );
        self.window
            .paint_quad(fill(b, rgba(rgba_)).corner_radii(px(round.min(hw).min(hh))));
    }
    fn disc(&mut self, x: f32, y: f32, r: f32, c: u32) {
        self.shape(x, y, r, r, r, c);
    }
    /// A glow: a translucent disc at a third of its strength.
    fn light(&mut self, x: f32, y: f32, r: f32, c: u32) {
        let a = (c & 0xff) / 3;
        self.disc(x, y, r, (c & 0xffffff00) | a);
    }
}

pub(crate) fn paint(game: &Game, window: &mut Window, bounds: Bounds<Pixels>) {
    let f = fixed();
    let s = &game.sim;
    let (cx, cy) = (game.view_x(), game.view_y());
    let (w, h) = (f32::from(bounds.size.width), f32::from(bounds.size.height));
    let tick = game.tick;
    let mut pen = Pen {
        window,
        origin: (f32::from(bounds.origin.x), f32::from(bounds.origin.y)),
    };
    pen.window.paint_quad(fill(bounds, rgba(0x0d1a17ff)));
    for &(x, y, r, c) in &f.ground {
        pen.shape(x - cx, y - cy, r * 0.4, r * 0.4, r, c);
    }
    let (fx, fy) = (sim::FIRE_X - cx, sim::FIRE_Y - cy);
    pen.shape(fx, fy, 60.0, 60.0, 60.0, 0x2a3328ff);
    for &(x, y) in &f.tufts {
        pen.shape(x - cx - 4.0, y - cy, 1.0, 4.0, 1.0, 0x2c4a33ff);
        pen.shape(x - cx, y - cy - 2.0, 1.0, 6.0, 1.0, 0x35583cff);
        pen.shape(x - cx + 4.0, y - cy + 1.0, 1.0, 3.0, 1.0, 0x2c4a33ff);
    }
    let heat = s.fire as f32 / 100.0;
    pen.light(fx, fy, 150.0 + 190.0 * heat + 14.0 * wave(tick, 47), 0xff8a3000 | (70 + (50.0 * heat) as u32));
    pen.light(fx, fy, 70.0 + 90.0 * heat + 8.0 * wave(tick, 29), 0xffb04a00 | 110);
    if s.burst > 0 {
        let gone = 1.0 - s.burst as f32 / sim::BURST_STEPS as f32;
        pen.light(
            s.x - cx,
            s.y - cy,
            40.0 + (sim::FLARE_REACH - 10.0) * gone * 1.4,
            0xffd98000 | (230.0 * (1.0 - gone)) as u32,
        );
    }
    // the bonfire
    pen.shape(fx - 4.0, fy + 9.0, 21.0, 4.5, 4.0, 0x4a3020ff);
    pen.shape(fx + 5.0, fy + 14.0, 19.0, 4.5, 4.0, 0x5c3c26ff);
    let k = 0.55 + 0.45 * heat;
    for (dx, up, r, period, c) in [
        (0.0, 10.0, 19.0, 37, 0xe8501cff),
        (-8.0, 10.0, 12.0, 23, 0xf07a24ff),
        (9.0, 12.0, 11.0, 31, 0xf07a24ff),
        (0.0, 12.0, 11.0, 19, 0xffc04cff),
        (1.0, 9.0, 6.0, 13, 0xfff0b8ff),
    ] {
        let v = wave(tick + period * 3, period);
        pen.shape(
            fx + dx + (v - 0.5) * 4.0,
            fy + 6.0 - up * k - v * 5.0,
            r * k * 0.7,
            r * k * (1.0 + v * 0.25),
            r,
            c,
        );
    }
    // shades
    for i in 0..s.foes.size() {
        let kind = s.foes.kind[i];
        if kind == 0 {
            continue;
        }
        let r = sim::RADIUS[kind as usize];
        let x = s.foes.x[i] - cx;
        let y = s.foes.y[i] - cy - wave(tick + i as i32 * 17, 53) * 3.0;
        let sr = r * 0.9;
        pen.shape(x, s.foes.y[i] - cy + r, sr, sr * 0.35, sr, 0x00000070);
        pen.shape(x, y, r * 0.75, r * 0.8, r, 0x1c1030ff);
        pen.shape(x, y + r * 0.35, r * 0.6, r * 0.5, r, 0x2c1a4cff);
        let dx = s.foes.dx[i] * 1.6;
        let dy = s.foes.dy[i] * 1.2;
        let e = r * 0.14 + 1.0;
        let c = if kind == sim::BIG {
            0xff5a5aff
        } else if kind == sim::QUICK {
            0x7ae0ffff
        } else {
            0xd9a8ffff
        };
        pen.light(x + dx, y + dy - r * 0.1, r * 1.1, (c & 0xffffff00) | 60);
        pen.shape(x + dx - r * 0.3, y + dy - r * 0.1, e, e * 1.4, e, c);
        pen.shape(x + dx + r * 0.3, y + dy - r * 0.1, e, e * 1.4, e, c);
    }
    // the keeper
    let (x, y) = (s.x - cx, s.y - cy);
    pen.light(x, y, 150.0 + 6.0 * wave(tick, 41), 0xffc07034);
    pen.shape(x, y + 17.0, 13.0, 13.0 * 0.35, 13.0, 0x00000070);
    let shown = if s.safe > 0 && (s.safe / 4) % 2 == 0 { 0x90 } else { 0xff };
    pen.shape(x, y + 3.0, 11.0, 14.0, 10.0, 0xb8452e00 | shown);
    pen.shape(x, y + 11.0, 11.0, 5.0, 4.0, 0x93342400 | shown);
    pen.disc(x, y - 13.0, 10.5, 0xb8452e00 | shown);
    pen.disc(x + s.face_x * 2.5, y - 12.0 + s.face_y * 2.0, 7.0, 0xf0d2b0ff);
    let (hx, hy) = (x + s.face_x * 16.0, y + s.face_y * 12.0);
    pen.light(hx, hy, 34.0, 0xffc060a0);
    pen.shape(hx, hy, 4.0, 5.0, 2.0, 0xffe6a8ff);
    for i in 0..s.sparks.size() {
        if s.sparks.kind[i] != 0 {
            let a = (s.sparks.age[i] * 11).min(255) as u32;
            pen.light(s.sparks.x[i] - cx, s.sparks.y[i] - cy, 5.0, 0xffc46000 | a);
        }
    }
    for i in 0..s.balls.size() {
        if s.balls.kind[i] != 0 {
            let (x, y) = (s.balls.x[i] - cx, s.balls.y[i] - cy);
            pen.light(x, y, 46.0, 0xffb45078);
            pen.light(x, y, 14.0, 0xffe0a0ff);
            pen.disc(x, y, 4.5, 0xfff6dcff);
        }
    }
    for &(tx, ty, r) in &f.trees {
        let (sx, sy) = (tx - cx, ty - cy);
        let dx = s.x - tx;
        let dy = s.y - (ty - r * 0.8);
        let a = if dx * dx + dy * dy < r * r * 1.7 { 0x60 } else { 0xff };
        let sr = r * 0.7;
        pen.shape(sx, sy + 6.0, sr, sr * 0.35, sr, 0x00000070);
        pen.shape(sx, sy - r * 0.1, r * 0.13, r * 0.45, 3.0, 0x3a2a20ff);
        pen.disc(sx - r * 0.42, sy - r * 0.75, r * 0.55, 0x15301f00 | a);
        pen.disc(sx + r * 0.42, sy - r * 0.7, r * 0.58, 0x15301f00 | a);
        pen.disc(sx, sy - r * 1.05, r * 0.68, 0x1b3d2700 | a);
        pen.disc(sx - r * 0.12, sy - r * 1.2, r * 0.42, 0x24503300 | a);
    }
    // darken the edges
    pen.shape(w / 2.0, -60.0, w, 30.0 + 75.0, 0.0, 0x02060a58);
    pen.shape(w / 2.0, h + 60.0, w, 30.0 + 75.0, 0.0, 0x02060a58);
    pen.shape(-60.0, h / 2.0, 30.0 + 85.0, h, 0.0, 0x02060a58);
    pen.shape(w + 60.0, h / 2.0, 30.0 + 85.0, h, 0.0, 0x02060a58);
    let light = 1.0 - (s.left as f32 / (20.0 * 60.0)).min(1.0);
    if light > 0.0 {
        pen.shape(w / 2.0, h / 2.0, w, h, 0.0, 0x9c84c000 | (light * 90.0) as u32);
    }
}
