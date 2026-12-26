//! One night of the game, ported line by line from Solfege's
//! `examples/bench-game/game/src/main/scala/solfege/benchgame/Sim.scala`.
//!
//! The same seed and the same commands give bit-identical state on both sides:
//! only `+ - * /` and `sqrt` on `f32`, evaluated in the same order as the Scala
//! code, and the same xorshift32 generator.

pub(crate) const WIDTH: f32 = 1600.0;
pub(crate) const HEIGHT: f32 = 1000.0;
pub(crate) const FIRE_X: f32 = 800.0;
pub(crate) const FIRE_Y: f32 = 500.0;
pub(crate) const MAX_HP: i32 = 100;
pub(crate) const NIGHT_STEPS: i32 = 90 * 60;
pub(crate) const FLARE_STEPS: i32 = 6 * 60;
pub(crate) const BURST_STEPS: i32 = 24;
pub(crate) const FLARE_REACH: f32 = 190.0;
pub(crate) const HIT_STEPS: i32 = 42;
const PACE: f32 = 2.7;

pub(crate) const BIG: i32 = 2;
pub(crate) const QUICK: i32 = 3;
pub(crate) const SHADE: i32 = 1;
pub(crate) const HEALTH: [i32; 4] = [0, 22, 64, 12];
pub(crate) const RADIUS: [f32; 4] = [0.0, 15.0, 25.0, 11.0];
const SPEED: [f32; 4] = [0.0, 1.15, 0.75, 2.0];
const BITE: [i32; 4] = [0, 7, 14, 5];
const WORTH: [i32; 4] = [0, 10, 30, 20];

fn within(v: f32, lo: f32, hi: f32) -> f32 {
    // Scala: math.max(lo, math.min(hi, v))
    max_f(lo, min_f(hi, v))
}
fn min_f(a: f32, b: f32) -> f32 {
    if a <= b { a } else { b }
}
fn max_f(a: f32, b: f32) -> f32 {
    if a >= b { a } else { b }
}
fn sqrt(v: f32) -> f32 {
    (v as f64).sqrt() as f32
}
fn length(x: f32, y: f32) -> f32 {
    sqrt(x * x + y * y)
}

/// A fixed number of reusable slots. A slot whose `kind` is 0 is free.
pub(crate) struct Slots {
    pub(crate) kind: Vec<i32>,
    pub(crate) x: Vec<f32>,
    pub(crate) y: Vec<f32>,
    pub(crate) dx: Vec<f32>,
    pub(crate) dy: Vec<f32>,
    pub(crate) hp: Vec<i32>,
    pub(crate) age: Vec<i32>,
}

impl Slots {
    pub(crate) fn new(size: usize) -> Self {
        Self {
            kind: vec![0; size],
            x: vec![0.0; size],
            y: vec![0.0; size],
            dx: vec![0.0; size],
            dy: vec![0.0; size],
            hp: vec![0; size],
            age: vec![0; size],
        }
    }
    pub(crate) fn size(&self) -> usize {
        self.kind.len()
    }
    #[allow(clippy::too_many_arguments)]
    fn add(&mut self, k: i32, px: f32, py: f32, vx: f32, vy: f32, health: i32, life: i32) {
        if let Some(i) = self.kind.iter().position(|&k| k == 0) {
            self.kind[i] = k;
            self.x[i] = px;
            self.y[i] = py;
            self.dx[i] = vx;
            self.dy[i] = vy;
            self.hp[i] = health;
            self.age[i] = life;
        }
    }
    #[allow(dead_code)]
    pub(crate) fn count(&self) -> usize {
        self.kind.iter().filter(|&&k| k != 0).count()
    }
}

/// One step's worth of input.
#[derive(Default)]
pub(crate) struct Command {
    pub(crate) walk_x: i32,
    pub(crate) walk_y: i32,
    pub(crate) aim_x: f32,
    pub(crate) aim_y: f32,
    pub(crate) shoot: bool,
    pub(crate) flare: bool,
}

/// What happened during the night; becomes a notice on screen.
pub(crate) enum News {
    Slain(i32, i32),
    FireHurt(i32),
    FlareReady,
}

pub(crate) struct Sim {
    pub(crate) x: f32,
    pub(crate) y: f32,
    pub(crate) hp: i32,
    pub(crate) face_x: f32,
    pub(crate) face_y: f32,
    pub(crate) safe: i32,
    cool: i32,
    pub(crate) charge: i32,
    pub(crate) burst: i32,
    pub(crate) fire: i32,
    pub(crate) left: i32,
    pub(crate) steps: i32,
    pub(crate) score: i32,
    pub(crate) slain: i32,
    pub(crate) foes: Slots,
    pub(crate) balls: Slots,
    pub(crate) sparks: Slots,
    pub(crate) hits: Slots,
    spawn_in: i32,
    rng: i32,
    pub(crate) news: Vec<News>,
}

impl Sim {
    pub(crate) fn new(seed: i32) -> Self {
        Self {
            x: FIRE_X,
            y: FIRE_Y + 110.0,
            hp: MAX_HP,
            face_x: 0.0,
            face_y: 1.0,
            safe: 0,
            cool: 0,
            charge: FLARE_STEPS,
            burst: 0,
            fire: 100,
            left: NIGHT_STEPS,
            steps: 0,
            score: 0,
            slain: 0,
            foes: Slots::new(24),
            balls: Slots::new(48),
            sparks: Slots::new(256),
            hits: Slots::new(crate::game::HITS),
            spawn_in: 60,
            rng: if seed == 0 { 1 } else { seed },
            news: Vec::new(),
        }
    }

    pub(crate) fn over(&self) -> bool {
        self.hp <= 0 || self.fire <= 0
    }
    pub(crate) fn dawn(&self) -> bool {
        self.left <= 0
    }

    /// 0..n-1 (xorshift32).
    fn dice(&mut self, n: i32) -> i32 {
        let mut r = self.rng;
        r ^= r << 13;
        r ^= ((r as u32) >> 17) as i32;
        r ^= r << 5;
        self.rng = r;
        (r & 0x7fff_ffff) % n
    }

    pub(crate) fn step(&mut self, c: &Command, crowd: i32) {
        self.steps += 1;
        self.left -= 1;
        self.walk(c);
        if self.cool > 0 {
            self.cool -= 1;
        }
        if self.safe > 0 {
            self.safe -= 1;
        }
        if self.burst > 0 {
            self.burst -= 1;
        }
        if self.charge < FLARE_STEPS {
            self.charge += 1;
            if self.charge == FLARE_STEPS {
                self.news.push(News::FlareReady);
            }
        }
        if c.shoot && self.cool == 0 {
            self.shoot();
        }
        if c.flare && self.charge == FLARE_STEPS {
            self.flare();
        }
        self.spawn(crowd);
        for i in 0..self.foes.size() {
            if self.foes.kind[i] != 0 {
                self.chase(i);
            }
        }
        self.apart();
        for i in 0..self.balls.size() {
            if self.balls.kind[i] != 0 {
                self.fly(i);
            }
        }
        for i in 0..self.sparks.size() {
            if self.sparks.kind[i] != 0 {
                let s = &mut self.sparks;
                s.x[i] += s.dx[i];
                s.y[i] += s.dy[i];
                s.dx[i] *= 0.92;
                s.dy[i] *= 0.92;
                wane(s, i);
            }
        }
        for i in 0..self.hits.size() {
            if self.hits.kind[i] != 0 {
                self.hits.y[i] -= 0.7;
                wane(&mut self.hits, i);
            }
        }
    }

    fn walk(&mut self, c: &Command) {
        let pace = if c.walk_x != 0 && c.walk_y != 0 {
            PACE * 0.707_106_77
        } else {
            PACE
        };
        self.x = within(self.x + c.walk_x as f32 * pace, 24.0, WIDTH - 24.0);
        self.y = within(self.y + c.walk_y as f32 * pace, 24.0, HEIGHT - 24.0);
        let dx = c.aim_x - self.x;
        let dy = c.aim_y - self.y;
        let d = length(dx, dy);
        if d > 1.0 {
            self.face_x = dx / d;
            self.face_y = dy / d;
        }
    }

    fn shoot(&mut self) {
        self.cool = 11;
        let (x, y, fx, fy) = (self.x, self.y, self.face_x, self.face_y);
        self.balls
            .add(1, x + fx * 16.0, y + fy * 16.0 - 6.0, fx * 9.0, fy * 9.0, 0, 80);
    }

    fn flare(&mut self) {
        self.charge = 0;
        self.burst = BURST_STEPS;
        for i in 0..self.foes.size() {
            if self.foes.kind[i] != 0 {
                let dx = self.foes.x[i] - self.x;
                let dy = self.foes.y[i] - self.y;
                if dx * dx + dy * dy < FLARE_REACH * FLARE_REACH {
                    let n = 24 + self.dice(9);
                    self.hurt(i, n, dx, dy);
                }
            }
        }
        let (x, y) = (self.x, self.y);
        self.scatter(x, y, 28, 5.5);
    }

    fn spawn(&mut self, crowd: i32) {
        self.spawn_in -= 1;
        if self.spawn_in <= 0 && !self.dawn() {
            self.spawn_in = 14.max((150 - self.steps / 60) / (crowd * 2 - 1));
            let kind = match self.dice(10) {
                0 | 1 => BIG,
                2..=4 => QUICK,
                _ => SHADE,
            };
            let along = self.dice(1000) as f32 / 1000.0;
            let (px, py) = match self.dice(4) {
                0 => (along * WIDTH, -30.0),
                1 => (along * WIDTH, HEIGHT + 30.0),
                2 => (-30.0, along * HEIGHT),
                _ => (WIDTH + 30.0, along * HEIGHT),
            };
            self.foes
                .add(kind, px, py, 0.0, 0.0, HEALTH[kind as usize], 0);
        }
    }

    /// A shade heads for the keeper when close, otherwise for the bonfire.
    fn chase(&mut self, i: usize) {
        self.foes.age[i] += 1;
        let k = self.foes.kind[i] as usize;
        let px = self.x - self.foes.x[i];
        let py = self.y - self.foes.y[i];
        let near = px * px + py * py < 230.0 * 230.0;
        let tx = if near { px } else { FIRE_X - self.foes.x[i] };
        let ty = if near { py } else { FIRE_Y - self.foes.y[i] };
        let d = max_f(1.0, length(tx, ty));
        let v = SPEED[k];
        self.foes.dx[i] += (tx / d * v - self.foes.dx[i]) * 0.08;
        self.foes.dy[i] += (ty / d * v - self.foes.dy[i]) * 0.08;
        self.foes.x[i] += self.foes.dx[i];
        self.foes.y[i] += self.foes.dy[i];
        let touch = RADIUS[k] + 12.0;
        if px * px + py * py < touch * touch && self.safe == 0 {
            let n = BITE[k] + self.dice(4);
            self.hp = 0.max(self.hp - n);
            self.safe = 45;
            let (x, y) = (self.x, self.y);
            self.hits.add(1, x, y - 34.0, 0.0, 0.0, -n, HIT_STEPS);
            self.foes.dx[i] -= tx / d * 7.0;
            self.foes.dy[i] -= ty / d * 7.0;
        }
        let fx = FIRE_X - self.foes.x[i];
        let fy = FIRE_Y - self.foes.y[i];
        if fx * fx + fy * fy < 34.0 * 34.0 {
            self.fire = 0.max(self.fire - BITE[k]);
            let (x, y) = (self.foes.x[i], self.foes.y[i]);
            self.scatter(x, y, 10, 3.0);
            self.foes.kind[i] = 0;
            self.news.push(News::FireHurt(self.fire));
        }
    }

    /// Shades push each other apart so they don't overlap.
    fn apart(&mut self) {
        let f = &mut self.foes;
        for i in 0..f.size() {
            if f.kind[i] == 0 {
                continue;
            }
            for j in 0..f.size() {
                if f.kind[j] == 0 {
                    continue;
                }
                if j > i {
                    let dx = f.x[j] - f.x[i];
                    let dy = f.y[j] - f.y[i];
                    let want = (RADIUS[f.kind[i] as usize] + RADIUS[f.kind[j] as usize]) * 0.9;
                    let d2 = dx * dx + dy * dy;
                    if d2 < want * want && d2 > 0.01 {
                        let d = sqrt(d2);
                        let push = (want - d) * 0.25 / d;
                        f.x[i] -= dx * push;
                        f.y[i] -= dy * push;
                        f.x[j] += dx * push;
                        f.y[j] += dy * push;
                    }
                }
            }
        }
    }

    fn fly(&mut self, i: usize) {
        self.balls.x[i] += self.balls.dx[i];
        self.balls.y[i] += self.balls.dy[i];
        wane(&mut self.balls, i);
        if self.balls.age[i] % 3 == 0 {
            let (x, y) = (self.balls.x[i], self.balls.y[i]);
            let vx = (self.dice(7) - 3) as f32 * 0.15;
            let vy = (self.dice(7) - 3) as f32 * 0.15;
            self.sparks.add(1, x, y, vx, vy, 0, 14);
        }
        let mut j = 0;
        while j < self.foes.size() && self.balls.kind[i] != 0 {
            if self.foes.kind[j] != 0 {
                let dx = self.foes.x[j] - self.balls.x[i];
                let dy = self.foes.y[j] - self.balls.y[i];
                let r = RADIUS[self.foes.kind[j] as usize] + 6.0;
                if dx * dx + dy * dy < r * r {
                    self.balls.kind[i] = 0;
                    let base = 8 + self.dice(5);
                    let n = base * if self.dice(8) == 0 { 2 } else { 1 };
                    let (bdx, bdy) = (self.balls.dx[i], self.balls.dy[i]);
                    self.hurt(j, n, bdx, bdy);
                }
            }
            j += 1;
        }
    }

    fn hurt(&mut self, i: usize, n: i32, dx: f32, dy: f32) {
        let d = max_f(1.0, length(dx, dy));
        let k = self.foes.kind[i] as usize;
        self.foes.hp[i] -= n;
        self.foes.dx[i] += dx / d * 3.0;
        self.foes.dy[i] += dy / d * 3.0;
        let (x, y) = (self.foes.x[i], self.foes.y[i]);
        self.hits
            .add(1, x, y - RADIUS[k] - 14.0, 0.0, 0.0, n, HIT_STEPS);
        self.scatter(x, y, 5, 2.5);
        if self.foes.hp[i] <= 0 {
            self.scatter(x, y, 12, 3.5);
            self.foes.kind[i] = 0;
            self.score += WORTH[k];
            self.slain += 1;
            self.news.push(News::Slain(k as i32, WORTH[k]));
        }
    }

    /// Embers.
    fn scatter(&mut self, px: f32, py: f32, n: i32, v: f32) {
        for _ in 0..n {
            let vx = (self.dice(201) - 100) as f32 / 100.0;
            let vy = (self.dice(201) - 100) as f32 / 100.0;
            let life = 16 + self.dice(18);
            self.sparks.add(1, px, py, vx * v, vy * v, 0, life);
        }
    }
}

fn wane(s: &mut Slots, i: usize) {
    s.age[i] -= 1;
    if s.age[i] <= 0 {
        s.kind[i] = 0;
    }
}
