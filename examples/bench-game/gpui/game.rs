//! The game around the simulation, ported from Solfege's
//! `examples/bench-game/game/src/main/scala/solfege/benchgame/Game.scala`.
//!
//! One frame does, in this order (the same order as the Solfege side):
//!
//! 1. run what the UI asked for during the previous frame
//!    (start, resume, back to title, quit, flare button),
//! 2. deliver this frame's input (the UI may use it; the rest goes to the game),
//! 3. advance one step while playing,
//! 4. place the camera and compute the values the UI shows.

use crate::sim::{self, Command, News, Sim, Slots};

pub(crate) const STEP_US: i64 = 16_667;
pub(crate) const TAGS: usize = 24;
pub(crate) const HITS: usize = 12;
const NOTICE_STEPS: i32 = 240;
const NOTICE_MAX: usize = 5;
pub(crate) const CROWD: i32 = 3;
pub(crate) const NAMES: [&str; 4] = ["", "影", "大きな影", "速い影"];

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub(crate) enum Mode {
    Title = 0,
    Playing = 1,
    Paused = 2,
    Over = 3,
    Dawn = 4,
}

/// Something the UI asked for. Runs at the start of the next frame.
#[derive(Clone, Copy, Debug)]
pub(crate) enum Ask {
    Start,
    Resume,
    ToTitle,
    Quit,
    Flare,
}

#[derive(Clone, Copy, PartialEq, Eq)]
pub(crate) enum Key {
    W,
    A,
    S,
    D,
    Space,
    Escape,
}

pub(crate) struct Notice {
    pub(crate) id: i32,
    pub(crate) text: String,
    left: i32,
}

/// A name tag over a shade: name index (0 = empty), x, y, health (0..100).
#[derive(Clone, Copy, Default)]
pub(crate) struct Tag {
    pub(crate) name: i32,
    pub(crate) x: i64,
    pub(crate) y: i64,
    pub(crate) hp: i64,
}

/// A damage number: value (0 = empty, negative = taken by the keeper), x, y, opacity (0..100).
#[derive(Clone, Copy, Default)]
pub(crate) struct Hit {
    pub(crate) n: i64,
    pub(crate) x: i64,
    pub(crate) y: i64,
    pub(crate) alpha: i64,
}

pub(crate) struct Game {
    pub(crate) mode: Mode,
    night: i32,
    pub(crate) sim: Sim,
    pub(crate) quitting: bool,
    command: Command,
    held: [bool; 6],
    pulling: bool,
    pub(crate) mouse_x: f32,
    pub(crate) mouse_y: f32,
    elapsed_us: i64,
    clock_us: i64,
    shake: i32,
    pub(crate) notices: Vec<Notice>,
    notice_id: i32,
    pub(crate) tick: i32,
    cam_x: f32,
    cam_y: f32,
    pub(crate) asks: Vec<Ask>,
    // What the UI shows (the Solfege side publishes the same values as topics).
    pub(crate) tags: [Tag; TAGS],
    pub(crate) hits: [Hit; HITS],
}

fn whole(v: f32) -> f32 {
    // Scala: math.floor(v + 0.5f).toFloat (floor on a double, then back to float)
    ((v + 0.5) as f64).floor() as f32
}
fn along(at: f32, view: f32, size: f32) -> f32 {
    if view >= size {
        (size - view) / 2.0
    } else {
        let hi = size - view;
        let v = at - view / 2.0;
        let m = if hi <= v { hi } else { v };
        if 0.0 >= m { 0.0 } else { m }
    }
}

impl Game {
    pub(crate) fn new(seed: i32) -> Self {
        Self {
            mode: Mode::Title,
            night: seed,
            sim: Sim::new(seed),
            quitting: false,
            command: Command::default(),
            held: [false; 6],
            pulling: false,
            mouse_x: 0.0,
            mouse_y: 0.0,
            elapsed_us: 0,
            clock_us: 0,
            shake: 0,
            notices: Vec::new(),
            notice_id: 0,
            tick: 0,
            cam_x: 0.0,
            cam_y: 0.0,
            asks: Vec::new(),
            tags: [Tag::default(); TAGS],
            hits: [Hit::default(); HITS],
        }
    }

    /// The forest coordinate at the top-left of the screen.
    pub(crate) fn view_x(&self) -> f32 {
        self.cam_x
    }
    pub(crate) fn view_y(&self) -> f32 {
        self.cam_y
    }

    fn begin(&mut self) {
        self.sim = Sim::new(self.night);
        self.night += 1;
        self.notices.clear();
        self.release();
        self.mode = Mode::Playing;
    }
    fn leave(&mut self) {
        self.sim = Sim::new(self.night);
        self.notices.clear();
        self.mode = Mode::Title;
    }
    fn release(&mut self) {
        self.held = [false; 6];
        self.pulling = false;
    }

    /// Step 1: what the UI asked for during the previous frame.
    pub(crate) fn run_asks(&mut self) {
        for ask in std::mem::take(&mut self.asks) {
            match ask {
                Ask::Start => self.begin(),
                Ask::Resume => {
                    if self.mode == Mode::Paused {
                        self.mode = Mode::Playing
                    }
                }
                Ask::ToTitle => self.leave(),
                Ask::Quit => self.quitting = true,
                Ask::Flare => self.command.flare = true,
            }
        }
    }

    // ---- Step 2: input the UI didn't use ----
    pub(crate) fn key_down(&mut self, k: Key, repeat: bool) {
        if self.mode != Mode::Playing {
            return;
        }
        self.held[k as usize] = true;
        if !repeat {
            match k {
                Key::Space => self.command.flare = true,
                Key::Escape => {
                    self.release();
                    self.mode = Mode::Paused;
                }
                _ => {}
            }
        }
    }
    pub(crate) fn key_up(&mut self, k: Key) {
        self.held[k as usize] = false;
    }
    /// A left press that no UI element took.
    pub(crate) fn press(&mut self, x: f32, y: f32) {
        if self.mode == Mode::Playing {
            self.aim(x, y);
            self.pulling = true;
        }
    }
    /// Releases and moves are remembered whether or not the UI used them.
    pub(crate) fn lift(&mut self) {
        self.pulling = false;
    }
    pub(crate) fn aim(&mut self, x: f32, y: f32) {
        self.mouse_x = x;
        self.mouse_y = y;
    }
    #[allow(dead_code)]
    pub(crate) fn focus_lost(&mut self) {
        self.release();
        if self.mode == Mode::Playing {
            self.mode = Mode::Paused;
        }
    }

    /// Steps 3 and 4. `w` and `h` are the UI surface in logical pixels.
    pub(crate) fn advance(&mut self, w: f32, h: f32) {
        let step = STEP_US.min(100_000);
        self.elapsed_us += step;
        self.tick = (self.elapsed_us / STEP_US) as i32;
        if self.mode == Mode::Playing {
            self.play(step);
        }
        let jolt = if self.shake > 0 { self.shake as f32 * 0.5 } else { 0.0 };
        if self.mode == Mode::Title {
            self.look(sim::FIRE_X - w * 0.2, sim::FIRE_Y - h * 0.04, w, h);
        } else {
            let x = self.sim.x + if self.tick % 4 < 2 { jolt } else { -jolt };
            let y = self.sim.y + if self.tick % 6 < 3 { jolt } else { -jolt };
            self.look(x, y, w, h);
        }
        self.publish(w, h);
    }

    fn look(&mut self, x: f32, y: f32, w: f32, h: f32) {
        self.cam_x = whole(along(x, w, sim::WIDTH));
        self.cam_y = whole(along(y, h, sim::HEIGHT));
    }

    fn play(&mut self, dt_us: i64) {
        self.clock_us += dt_us;
        while self.clock_us >= STEP_US && self.mode == Mode::Playing {
            self.clock_us -= STEP_US;
            let h = &self.held;
            self.command.walk_x = h[Key::D as usize] as i32 - h[Key::A as usize] as i32;
            self.command.walk_y = h[Key::S as usize] as i32 - h[Key::W as usize] as i32;
            self.command.aim_x = self.mouse_x + self.cam_x;
            self.command.aim_y = self.mouse_y + self.cam_y;
            self.command.shoot = self.pulling;
            let before = self.sim.hp;
            self.sim.step(&self.command, CROWD);
            for news in std::mem::take(&mut self.sim.news) {
                self.tell(news);
            }
            self.command.flare = false;
            self.shake = if self.sim.hp < before {
                14
            } else {
                0.max(self.shake - 1)
            };
            if self.notices.iter().any(|n| n.left <= 1) {
                self.notices.retain(|n| n.left > 1);
            }
            for n in &mut self.notices {
                n.left -= 1;
            }
            if self.sim.over() || self.sim.dawn() {
                self.release();
                self.mode = if self.sim.over() { Mode::Over } else { Mode::Dawn };
            }
        }
    }

    fn tell(&mut self, n: News) {
        let line = match n {
            News::Slain(k, score) => format!("{}をはらった　+{}", NAMES[k as usize], score),
            News::FireHurt(rest) => format!("かがり火が弱まった　(残り {}%)", rest),
            News::FlareReady => "はらい火の用意ができた".to_string(),
        };
        self.notice_id += 1;
        self.notices.push(Notice {
            id: self.notice_id,
            text: line,
            left: NOTICE_STEPS,
        });
        if self.notices.len() > NOTICE_MAX {
            let extra = self.notices.len() - NOTICE_MAX;
            self.notices.drain(..extra);
        }
    }

    fn publish(&mut self, w: f32, h: f32) {
        if self.mode == Mode::Title {
            return;
        }
        for i in 0..self.sim.foes.size() {
            let f = &self.sim.foes;
            let k = f.kind[i];
            let y = f.y[i] - if k == 0 { 0.0 } else { sim::RADIUS[k as usize] } - 30.0;
            let hp = if k == 0 { 0 } else { f.hp[i] * 100 / sim::HEALTH[k as usize] };
            self.tags[i] = self.tag(k, f.x[i], y, hp, w, h);
        }
        for i in 0..HITS {
            let s = &self.sim.hits;
            let on = s.kind[i] != 0;
            let mut hit = self.hits[i];
            hit.n = if on { s.hp[i] as i64 } else { 0 };
            if on {
                hit.x = (s.x[i] - self.cam_x) as i64;
                hit.y = (s.y[i] - self.cam_y) as i64;
                hit.alpha = 100.min(s.age[i] * 5) as i64;
            }
            self.hits[i] = hit;
        }
    }

    /// A tag's slot. Tags off screen are not shown.
    fn tag(&self, name: i32, x: f32, y: f32, hp: i32, w: f32, h: f32) -> Tag {
        let sx = x - self.cam_x;
        let sy = y - self.cam_y;
        let shown = name != 0 && sx > -40.0 && sx < w + 40.0 && sy > -20.0 && sy < h;
        if shown {
            Tag {
                name,
                x: sx as i64,
                y: sy as i64,
                hp: hp as i64,
            }
        } else {
            // Solfege keeps the old position words; only the name matters when hidden.
            Tag { name: 0, ..Tag::default() }
        }
    }

    /// The state's fingerprint (FNV-1a 64), mixed in the same order as the Solfege side.
    pub(crate) fn fingerprint(&self) -> u64 {
        let mut f: u64 = 0xcbf2_9ce4_8422_2325;
        let mut mix = |v: i32| {
            f = (f ^ (v as u32 as u64)).wrapping_mul(0x0000_0100_0000_01b3);
        };
        fn slots(s: &Slots, mix: &mut impl FnMut(i32)) {
            for i in 0..s.size() {
                mix(s.kind[i]);
                if s.kind[i] != 0 {
                    for v in [s.x[i], s.y[i], s.dx[i], s.dy[i]] {
                        mix(v.to_bits() as i32);
                    }
                    mix(s.hp[i]);
                    mix(s.age[i]);
                }
            }
        }
        let s = &self.sim;
        for v in [
            self.mode as i32,
            self.tick,
            s.steps,
            s.hp,
            s.fire,
            s.score,
            s.slain,
            s.left,
            s.charge,
            s.burst,
            s.safe,
        ] {
            mix(v);
        }
        for v in [
            s.x,
            s.y,
            s.face_x,
            s.face_y,
            self.cam_x,
            self.cam_y,
            self.mouse_x,
            self.mouse_y,
        ] {
            mix(v.to_bits() as i32);
        }
        mix(self.pulling as i32);
        mix(self.shake);
        slots(&s.foes, &mut mix);
        slots(&s.balls, &mut mix);
        slots(&s.sparks, &mut mix);
        slots(&s.hits, &mut mix);
        for n in &self.notices {
            mix(n.id);
            mix(n.left);
        }
        f
    }
}
