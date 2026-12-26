//! A small game for comparing GPUI with Solfege: the same game as Solfege's
//! `examples/bench-game` (a cut-down "灯守": title, battle, pause and the end),
//! written with GPUI's public API only.
//!
//! ```sh
//! cargo run --release -p gpui --example bench_game --features profiler -- \
//!     run --script SCRIPT --frames 5000 --out DIR --assets FONT_DIR
//! cargo run --release -p gpui --example bench_game --features profiler -- start --assets FONT_DIR
//! ```
//!
//! `run` replays an input script recorded by the Solfege side
//! (`bench-game record`) through `Window::dispatch_event`, one game step per
//! frame, and writes the same files as the Solfege side:
//!
//! - `frames.csv`: per frame, GPUI's draw time and its phases (from the
//!   `profiler` feature), the time painting the forest, the present call, the
//!   game's own time, the interval between presents, the element count, and
//!   every 60 frames the process's RSS and RssAnon;
//! - `trace.txt`: per frame, `frame mode fingerprint`;
//! - `landmarks.txt`: the rectangles of named UI elements, 5 frames after
//!   each scene change and every 500 frames;
//! - `info.txt`: the GPU and window.
//!
//! While a script runs, input from the OS is ignored: only scripted input
//! reaches the game.

mod game;
mod scenery;
mod sim;
mod view;

use std::{
    cell::RefCell,
    collections::HashMap,
    fs,
    io::Write as _,
    rc::Rc,
    time::{Duration, Instant},
};

use gpui::{
    App, AppContext as _, Bounds, Context, DispatchPhase, Entity, FocusHandle, FrameEvent, FrameTimingCollector,
    InteractiveElement as _, IntoElement, KeyDownEvent, KeyUpEvent, Keystroke, Modifiers,
    MouseButton, MouseDownEvent, MouseMoveEvent, MouseUpEvent, ParentElement as _, PlatformInput,
    Render, Styled as _, Window, WindowBounds, WindowOptions, canvas, div, point, px, size,
};
use gpui::prelude::*;
use gpui_platform::application;

use game::{Ask, Game, Key, Mode};

struct Args {
    command: String,
    named: HashMap<String, String>,
}

impl Args {
    fn parse() -> Self {
        let raw: Vec<String> = std::env::args().skip(1).collect();
        let mut named = HashMap::new();
        let mut command = String::new();
        let mut i = 0;
        while i < raw.len() {
            if let Some(k) = raw[i].strip_prefix("--") {
                if i + 1 < raw.len() && !raw[i + 1].starts_with("--") {
                    named.insert(k.to_string(), raw[i + 1].clone());
                    i += 1;
                } else {
                    named.insert(k.to_string(), String::new());
                }
            } else if command.is_empty() {
                command = raw[i].clone();
            }
            i += 1;
        }
        Self { command, named }
    }
    fn get(&self, k: &str) -> Option<&str> {
        self.named.get(k).map(|s| s.as_str())
    }
    fn int(&self, k: &str, default: usize) -> usize {
        self.get(k).and_then(|v| v.parse().ok()).unwrap_or(default)
    }
}

/// One line of the input script: `frame kind [a [b]]`.
#[derive(Clone, Debug)]
enum Input {
    Move(f32, f32),
    Down(f32, f32),
    Up(f32, f32),
    Key(String),
    KeyUp(String),
}

fn read_script(path: &str) -> HashMap<usize, Vec<Input>> {
    let text = fs::read_to_string(path).unwrap_or_else(|e| panic!("cannot read the script {path}: {e}"));
    let mut out: HashMap<usize, Vec<Input>> = HashMap::new();
    for line in text.lines().map(str::trim).filter(|l| !l.is_empty() && !l.starts_with('#')) {
        let p: Vec<&str> = line.split(' ').collect();
        let f: usize = p[0].parse().expect("frame number");
        let num = |i: usize| -> f32 { p[i].parse().expect("coordinate") };
        let e = match p[1] {
            "move" => Input::Move(num(2), num(3)),
            "down" => Input::Down(num(2), num(3)),
            "up" => Input::Up(num(2), num(3)),
            "key" => Input::Key(p[2].to_string()),
            "keyup" => Input::KeyUp(p[2].to_string()),
            other => panic!("unknown script line kind {other}"),
        };
        out.entry(f).or_default().push(e);
    }
    out
}

/// The script's key names and the keystroke GPUI receives for each.
fn keystroke(name: &str) -> Keystroke {
    let key = match name {
        "W" => "w",
        "A" => "a",
        "S" => "s",
        "D" => "d",
        "Space" => "space",
        "Escape" => "escape",
        other => panic!("unknown key {other}"),
    };
    Keystroke::parse(key).expect("keystroke")
}
fn game_key(k: &Keystroke) -> Option<Key> {
    Some(match k.key.as_str() {
        "w" => Key::W,
        "a" => Key::A,
        "s" => Key::S,
        "d" => Key::D,
        "space" => Key::Space,
        "escape" => Key::Escape,
        _ => return None,
    })
}

fn platform_input(e: &Input) -> PlatformInput {
    match e {
        Input::Move(x, y) => PlatformInput::MouseMove(MouseMoveEvent {
            position: point(px(*x), px(*y)),
            pressed_button: None,
            modifiers: Modifiers::default(),
        }),
        Input::Down(x, y) => PlatformInput::MouseDown(MouseDownEvent {
            button: MouseButton::Left,
            position: point(px(*x), px(*y)),
            modifiers: Modifiers::default(),
            click_count: 1,
            first_mouse: false,
        }),
        Input::Up(x, y) => PlatformInput::MouseUp(MouseUpEvent {
            button: MouseButton::Left,
            position: point(px(*x), px(*y)),
            modifiers: Modifiers::default(),
            click_count: 1,
        }),
        Input::Key(k) => PlatformInput::KeyDown(KeyDownEvent {
            keystroke: keystroke(k),
            is_held: false,
            prefer_character_input: false,
        }),
        Input::KeyUp(k) => PlatformInput::KeyUp(KeyUpEvent { keystroke: keystroke(k) }),
    }
}

/// CLOCK_MONOTONIC in nanoseconds, the clock the Solfege side and the launcher read.
fn mono_ns() -> i64 {
    let mut t = libc::timespec { tv_sec: 0, tv_nsec: 0 };
    // SAFETY: `t` is a valid, writable timespec for the duration of the call.
    unsafe { libc::clock_gettime(libc::CLOCK_MONOTONIC, &mut t) };
    t.tv_sec * 1_000_000_000 + t.tv_nsec
}

/// VmRSS and RssAnon of this process, in KiB.
fn memory() -> (i64, i64) {
    let s = fs::read_to_string("/proc/self/status").unwrap_or_default();
    let kib = |key: &str| {
        s.lines()
            .find(|l| l.starts_with(key))
            .and_then(|l| l[key.len()..].trim().split(' ').next()?.parse().ok())
            .unwrap_or(-1)
    };
    (kib("VmRSS:"), kib("RssAnon:"))
}

#[derive(Default, Clone)]
struct Row {
    mode: i32,
    started: Option<Instant>,
    game_ns: i64,
    world_ns: i64,
    elements: usize,
    rss: i64,
    anon: i64,
    draw_ns: i64,
    layout_ns: i64,
    prepaint_ns: i64,
    paint_ns: i64,
    present_ns: i64,
    present_at: Option<Instant>,
    present_end: Option<Instant>,
    /// When the game step (input + advance) ended.
    ended: Option<Instant>,
    /// Draws GPUI ran synchronously during the game step: a key event first
    /// draws a dirty window (`dispatch_key_event` -> `draw_if_dirty`).
    inline_draw_ns: i64,
    draws: u32,
}

struct BenchGame {
    game: Game,
    focus: FocusHandle,
    /// Scripted input is being delivered. Handlers ignore input from the OS.
    injecting: bool,
    script: HashMap<usize, Vec<Input>>,
    frames: usize,
    out: String,
    start_only: bool,
    /// The frame being prepared (1-based); 0 before the first.
    f: usize,
    /// The frames whose profiler events may still arrive; older ones are
    /// written out (as on the Solfege side, nothing per frame is kept).
    rows: std::collections::VecDeque<Row>,
    /// The frame number of `rows[0]`.
    first_row: usize,
    files: Option<Files>,
    last_present: Option<Instant>,
    total_draws: u64,
    marks: view::Marks,
    world_ns: Rc<RefCell<i64>>,
    collector: FrameTimingCollector,
    last_mode: Mode,
    look_at: usize,
    info: Vec<String>,
}

struct Files {
    csv: std::io::BufWriter<fs::File>,
    trace: std::io::BufWriter<fs::File>,
    marks: std::io::BufWriter<fs::File>,
}

impl BenchGame {
    fn ask(&mut self, a: Ask) {
        self.game.asks.push(a);
    }

    /// Attributes the profiler's draw and present events to the frames whose
    /// game step preceded them.
    fn collect(&mut self) {
        for event in self.collector.collect_unseen() {
            match event {
                FrameEvent::Draw(t) => {
                    if let Some(row) = self.row_before(t.draw_start) {
                        if row.ended.is_some_and(|e| t.draw_start < e) {
                            row.inline_draw_ns += (t.draw_end - t.draw_start).as_nanos() as i64;
                        }
                        row.draws += 1;
                        row.draw_ns += (t.draw_end - t.draw_start).as_nanos() as i64;
                        row.layout_ns += t.phases.request_layout.as_nanos() as i64;
                        row.prepaint_ns += t.phases.prepaint.as_nanos() as i64;
                        row.paint_ns += t.phases.paint.as_nanos() as i64;
                    }
                }
                FrameEvent::Present(p) => {
                    if let Some(row) = self.row_before(p.present_start) {
                        row.present_ns += (p.present_end - p.present_start).as_nanos() as i64;
                        row.present_at.get_or_insert(p.present_start);
                        row.present_end.get_or_insert(p.present_end);
                    }
                }
            }
        }
    }
    fn row_before(&mut self, at: Instant) -> Option<&mut Row> {
        self.rows
            .iter_mut()
            .rev()
            .find(|r| r.started.is_some_and(|s| s <= at))
    }

    /// Step 1 and the bookkeeping for the frame that was just drawn.
    fn begin_frame(&mut self, window: &mut Window) {
        self.collect();
        // Landmarks and element count of the frame just drawn (frame f).
        let marks: Vec<_> = self.marks.borrow_mut().drain(..).collect();
        if self.f > 0 {
            let f = self.f;
            let world = std::mem::take(&mut *self.world_ns.borrow_mut());
            self.row(f).world_ns = world;
            if (f == self.look_at || f % 500 == 0) && let Some(files) = self.files.as_mut() {
                for (name, b) in marks {
                    writeln!(files.marks,
                        "{f} {name} {:.1} {:.1} {:.1} {:.1}",
                        f32::from(b.origin.x),
                        f32::from(b.origin.y),
                        f32::from(b.size.width),
                        f32::from(b.size.height)
                    )
                    .expect("write landmarks");
                }
            }
            if f == 1 {
                println!("FIRST_FRAME_MONO_NS={}", mono_ns());
                let specs = window.gpu_specs();
                let size = window.viewport_size();
                self.info = vec![
                    "impl=gpui".into(),
                    format!(
                        "backend={}",
                        specs.as_ref().map(|s| s.driver_name.clone()).unwrap_or_default()
                    ),
                    format!(
                        "renderer={}",
                        specs.as_ref().map(|s| s.device_name.clone()).unwrap_or_default()
                    ),
                    format!(
                        "driver_info={}",
                        specs.as_ref().map(|s| s.driver_info.clone()).unwrap_or_default()
                    ),
                    format!(
                        "software_emulated={}",
                        specs.as_ref().map(|s| s.is_software_emulated).unwrap_or(true)
                    ),
                    format!(
                        "window={}x{}",
                        f32::from(size.width),
                        f32::from(size.height)
                    ),
                    format!("scale={}", window.scale_factor()),
                    format!(
                        "wayland={}",
                        std::env::var("WAYLAND_DISPLAY").map(|v| !v.is_empty()).unwrap_or(false)
                    ),
                    format!("elements_at_start={}", self.row(1).elements),
                ];
                if self.start_only {
                    println!("READY_MONO_NS={}", mono_ns());
                    for l in &self.info {
                        println!("{l}");
                    }
                }
            }
        }
        if self.f == 0 && !self.start_only {
            fs::create_dir_all(&self.out).expect("make the output directory");
            let open = |n: &str| std::io::BufWriter::new(fs::File::create(format!("{}/{n}", self.out)).expect("create an output file"));
            let mut files = Files { csv: open("frames.csv"), trace: open("trace.txt"), marks: open("landmarks.txt") };
            writeln!(
                files.csv,
                "frame,mode,draw_ns,request_layout_ns,prepaint_ns,paint_ns,world_ns,present_ns,game_ns,inline_draw_ns,interval_ns,latency_ns,draws,elements,rss_kib,anon_kib"
            )
            .expect("write frames.csv");
            self.files = Some(files);
        }
        // Profiler events for a frame arrive within the next frame or two.
        while self.rows.len() > 4 {
            self.flush_row();
        }
        self.f += 1;
        let (rss, anon) = if self.f % 60 == 0 || self.f == 1 { memory() } else { (-1, -1) };
        self.rows.push_back(Row {
            started: Some(Instant::now()),
            rss,
            anon,
            ..Row::default()
        });
        self.game.run_asks();
    }

    /// Steps 3 and 4.
    fn end_frame(&mut self, window: &Window) {
        let size = window.viewport_size();
        self.game.advance(f32::from(size.width), f32::from(size.height));
        self.game.quitting = false; // scripts never press "quit"; keep going if one does
        let f = self.f;
        let mode = self.game.mode;
        let print = self.game.fingerprint();
        if let Some(files) = self.files.as_mut() {
            writeln!(files.trace, "{f} {} {print:x}", mode as i32).expect("write trace.txt");
        }
        if mode != self.last_mode {
            self.last_mode = mode;
            self.look_at = f + 5;
        }
        let row = self.row(f);
        row.mode = mode as i32;
        let now = Instant::now();
        row.ended = Some(now);
        row.game_ns = row.started.map(|s| (now - s).as_nanos() as i64).unwrap_or(0);
    }

    fn row(&mut self, f: usize) -> &mut Row {
        let i = f - self.first_row;
        &mut self.rows[i]
    }

    /// Writes the oldest frame's row and forgets it.
    fn flush_row(&mut self) {
        let Some(r) = self.rows.pop_front() else { return };
        let frame = self.first_row;
        self.first_row += 1;
        let interval = match (self.last_present, r.present_at) {
            (Some(a), Some(b)) => (b - a).as_nanos() as i64,
            _ => 0,
        };
        if r.present_at.is_some() {
            self.last_present = r.present_at;
        }
        self.total_draws += r.draws as u64;
        let Some(files) = self.files.as_mut() else { return };
        if frame > self.frames {
            return;
        }
        let opt = |v: i64| if v >= 0 { v.to_string() } else { String::new() };
        writeln!(
            files.csv,
            "{},{},{},{},{},{},{},{},{},{},{},{},{},{},{},{}",
            frame,
            r.mode,
            r.draw_ns,
            r.layout_ns,
            r.prepaint_ns,
            r.paint_ns,
            r.world_ns,
            r.present_ns,
            r.game_ns - r.inline_draw_ns,
            r.inline_draw_ns,
            interval,
            match (r.started, r.present_end) {
                (Some(a), Some(b)) => (b - a).as_nanos() as i64,
                _ => 0,
            },
            r.draws,
            r.elements,
            opt(r.rss),
            opt(r.anon)
        )
        .expect("write frames.csv");
    }

    fn finish(&mut self) -> std::io::Result<()> {
        self.collect();
        while !self.rows.is_empty() {
            self.flush_row();
        }
        if let Some(mut files) = self.files.take() {
            files.csv.flush()?;
            files.trace.flush()?;
            files.marks.flush()?;
        }
        let lines = self.info.iter().map(|l| format!("{l}\n")).collect::<String>();
        fs::write(format!("{}/info.txt", self.out), lines)?;
        Ok(())
    }
}

impl Render for BenchGame {
    fn render(&mut self, _window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let me = cx.entity().downgrade();
        let on_ask: Rc<dyn Fn(Ask, &mut App)> = Rc::new(move |a, cx: &mut App| {
            me.update(cx, |this, _| {
                if this.injecting {
                    this.ask(a)
                }
            })
            .ok();
        });
        let mut ui = view::Ui {
            game: &self.game,
            marks: self.marks.clone(),
            count: 0,
            on_ask,
        };
        let content = ui.root();
        let count = ui.count + 2;
        if let Some(row) = self.rows.back_mut() {
            row.elements = count;
        }

        let entity = cx.entity();
        let world_ns = self.world_ns.clone();
        let world = canvas(
            |bounds, window, _| window.insert_hitbox(bounds, gpui::HitboxBehavior::Normal),
            move |bounds, hitbox, window, cx| {
                let t = Instant::now();
                view::world(&entity.read(cx).game, window, bounds);
                *world_ns.borrow_mut() += t.elapsed().as_nanos() as i64;
                // The game's own mouse handling. Presses only count when no UI
                // element in front takes them (Solfege's "solid" elements). Outside
                // the window nothing is in front, as on the Solfege side.
                let e = entity.clone();
                window.on_mouse_event(move |ev: &MouseDownEvent, phase, window, cx| {
                    if phase == DispatchPhase::Bubble
                        && ev.button == MouseButton::Left
                        && (hitbox.is_hovered_at(ev.position, window)
                            || !hitbox.bounds.contains(&ev.position))
                    {
                        e.update(cx, |this, _| {
                            if this.injecting {
                                this.game.press(f32::from(ev.position.x), f32::from(ev.position.y))
                            }
                        });
                    }
                });
                let e = entity.clone();
                window.on_mouse_event(move |ev: &MouseMoveEvent, phase, _, cx| {
                    if phase == DispatchPhase::Capture {
                        e.update(cx, |this, _| {
                            if this.injecting {
                                this.game.aim(f32::from(ev.position.x), f32::from(ev.position.y))
                            }
                        });
                    }
                });
                let e = entity.clone();
                window.on_mouse_event(move |ev: &MouseUpEvent, phase, _, cx| {
                    if phase == DispatchPhase::Capture && ev.button == MouseButton::Left {
                        e.update(cx, |this, _| {
                            if this.injecting {
                                this.game.lift()
                            }
                        });
                    }
                });
            },
        )
        .absolute()
        .inset_0();

        div()
            .size_full()
            .relative()
            .font_family(view::FAMILY)
            .track_focus(&self.focus)
            .on_key_down(cx.listener(|this, ev: &KeyDownEvent, _, _| {
                if !this.injecting {
                    return;
                }
                let Some(k) = game_key(&ev.keystroke) else { return };
                match (this.game.mode, k) {
                    // Esc closes the pause dialog and the end screen (Solfege's onCancel)
                    (Mode::Paused, Key::Escape) => this.ask(Ask::Resume),
                    (Mode::Over | Mode::Dawn, Key::Escape) => this.ask(Ask::ToTitle),
                    _ => this.game.key_down(k, ev.is_held),
                }
            }))
            .on_key_up(cx.listener(|this, ev: &KeyUpEvent, _, _| {
                if this.injecting
                    && let Some(k) = game_key(&ev.keystroke)
                {
                    this.game.key_up(k)
                }
            }))
            .child(world)
            .child(content)
    }
}

fn schedule(window: &mut Window, view: Entity<BenchGame>) {
    window.on_next_frame(move |window, cx| {
        // 1. what the UI asked for during the previous frame
        let (done, events) = view.update(cx, |this, _| {
            this.begin_frame(window);
            let done = this.f > this.frames || (this.start_only && this.f > 1);
            let events = this.script.get(&this.f).cloned().unwrap_or_default();
            (done, events)
        });
        if done {
            view.update(cx, |this, _| {
                this.f -= 1;
                if !this.start_only {
                    this.finish().expect("write the results");
                    println!("frames: {}, draws: {}", this.frames, this.total_draws);
                }
            });
            cx.quit();
            return;
        }
        // 2. this frame's input, through GPUI's own dispatch (hit testing, focus)
        view.update(cx, |this, _| this.injecting = true);
        for e in &events {
            window.dispatch_event(platform_input(e), cx);
        }
        // 3 and 4.
        view.update(cx, |this, cx| {
            this.injecting = false;
            this.end_frame(window);
            cx.notify();
        });
        schedule(window, view);
    });
}

fn main() {
    let args = Args::parse();
    let start_only = args.command == "start";
    if args.command != "run" && !start_only {
        eprintln!("usage: bench_game run|start [--script FILE] [--frames N] [--out DIR] [--assets DIR]");
        std::process::exit(2);
    }
    let assets = args.get("assets").unwrap_or("../solfege/deps/vendor").to_string();
    let script = if start_only {
        HashMap::new()
    } else {
        read_script(args.get("script").expect("--script"))
    };
    let frames = args.int("frames", 5000);
    let out = args.get("out").unwrap_or("out/gpui").to_string();
    let (width, height) = (args.int("width", 1280) as f32, args.int("height", 720) as f32);

    // BENCH_NO_TRACE=1 leaves GPUI's profiler off: no timings, but shows what
    // the profiler itself costs in memory and time.
    let trace = std::env::var_os("BENCH_NO_TRACE").is_none();
    gpui::set_trace_enabled(trace);
    application().run(move |cx: &mut App| {
        let fonts = ["mplus1p-regular/MPLUS1p-Regular.ttf", "mplus1p-bold/MPLUS1p-Bold.ttf"]
            .iter()
            .map(|f| {
                std::borrow::Cow::Owned(
                    fs::read(format!("{assets}/{f}")).unwrap_or_else(|e| panic!("font {f}: {e}")),
                )
            })
            .collect();
        cx.text_system().add_fonts(fonts).expect("add fonts");
        let bounds = Bounds::centered(None, size(px(width), px(height)), cx);
        cx.open_window(
                WindowOptions {
                    window_bounds: Some(WindowBounds::Windowed(bounds)),
                    is_resizable: false,
                    // GPUI throttles an inactive window to about 30 fps by default
                    // (`inactive_frame_interval`, 33.3 ms). BENCH_NO_INACTIVE_THROTTLE=1
                    // turns that off, to tell focus changes apart from other causes.
                    inactive_frame_interval: if std::env::var_os("BENCH_NO_INACTIVE_THROTTLE").is_some() {
                        None
                    } else {
                        WindowOptions::default().inactive_frame_interval
                    },
                    ..Default::default()
                },
                move |window, cx| {
                    let focus = cx.focus_handle();
                    window.focus(&focus, cx);
                    let view = cx.new(|_| BenchGame {
                        game: Game::new(1),
                        focus,
                        injecting: false,
                        script,
                        frames,
                        out,
                        start_only,
                        f: 0,
                        rows: Default::default(),
                        first_row: 1,
                        files: None,
                        last_present: None,
                        total_draws: 0,
                        marks: Rc::new(RefCell::new(Vec::new())),
                        world_ns: Rc::new(RefCell::new(0)),
                        collector: FrameTimingCollector::new(),
                        last_mode: Mode::Title,
                        look_at: 5,
                        info: Vec::new(),
                    });
                    schedule(window, view.clone());
                    view
                },
            )
            .detach_and_log_err(cx);
        cx.activate(true);
        let _ = Duration::ZERO;
    });
}
