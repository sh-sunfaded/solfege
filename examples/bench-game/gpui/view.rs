//! The screens, transcribed from Solfege's
//! `examples/bench-game/ui/src/main/scala/solfege/benchgame/ui/Main.scala`
//! with the same sizes and colors.
//!
//! Solfege lays out with Yoga, whose boxes default to a column that doesn't
//! shrink. GPUI's divs default to block and to a shrinking row, so every box
//! here is made a non-shrinking flex column first (`b()`).

use std::{cell::RefCell, rc::Rc};

use gpui::{
    AnyElement, App, Bounds, Div, FontWeight, InteractiveElement as _, IntoElement,
    ParentElement as _, Pixels, SharedString, StatefulInteractiveElement as _, Styled as _,
    Window, canvas, div, prelude::FluentBuilder as _, px, relative, rgb, rgba,
};

use crate::game::{Ask, Game, HITS, Mode, NAMES, TAGS};

const AMBER: u32 = 0xf2a541;
const EMBER: u32 = 0xe8663a;
const BLOOD: u32 = 0xd84a4a;
const LEAF: u32 = 0x7fc06a;
const PAPER: u32 = 0xf6ecd8;
const FAINT: u32 = 0xa39c8f;
const KEY: u32 = 0x2b3340;
// Solfege's theme for this game (Theme.dark with these colors).
const PANEL: u32 = 0x141a22f0;
const FACE: u32 = 0x2a3442;
const OVER: u32 = 0x44546c;
const DOWN: u32 = 0x1c232e;
const OFF: u32 = 0x20262f;
const LINE: u32 = 0x465264;
const RADIUS: f32 = 6.0;

pub(crate) const FAMILY: &str = "M PLUS 1p";

/// Solfege's line height for a font size: the font's hhea ascent, descent and
/// gap (M PLUS 1p: 1075, 320 and 90 per 1000), each rounded to whole pixels.
fn line_height(size: f32) -> f32 {
    let r = |v: f32| (v + 0.5).floor();
    r(1.075 * size) + r(0.320 * size) + r(0.090 * size)
}

/// Where the UI elements whose positions are compared were laid out this frame.
pub(crate) type Marks = Rc<RefCell<Vec<(String, Bounds<Pixels>)>>>;

/// Builds the elements of one frame. Counts every element it makes.
pub(crate) struct Ui<'a> {
    pub(crate) game: &'a Game,
    pub(crate) marks: Marks,
    pub(crate) count: usize,
    pub(crate) on_ask: Rc<dyn Fn(Ask, &mut App)>,
}

impl Ui<'_> {
    /// A box as Solfege makes it: a flex column that doesn't shrink.
    fn b(&mut self) -> Div {
        self.count += 1;
        div().flex().flex_col().flex_shrink_0()
    }
    fn row(&mut self) -> Div {
        self.b().flex_row()
    }
    /// A text node: a box sized by its text, with Solfege's line height.
    fn text(&mut self, s: impl Into<SharedString>, size: f32, bold: bool, color: u32) -> Div {
        self.count += 1; // the text itself
        let d = self
            .b()
            .text_size(px(size))
            .line_height(px(line_height(size)))
            .text_color(rgb(color))
            .whitespace_nowrap()
            .child(s.into());
        if bold { d.font_weight(FontWeight::BOLD) } else { d }
    }
    /// Records the parent's bounds under `name` when it is laid out.
    fn probe(&mut self, name: String) -> AnyElement {
        self.probe_with_border(name, 0.)
    }
    /// An absolutely placed child covers its parent's padding box, so for a
    /// parent with a border the probe reaches out over the border.
    fn probe_with_border(&mut self, name: String, border: f32) -> AnyElement {
        self.count += 1;
        let marks = self.marks.clone();
        canvas(
            move |bounds, _, _| marks.borrow_mut().push((name, bounds)),
            |_, _, _, _| {},
        )
        .absolute()
        .inset(px(-border))
        .into_any_element()
    }
    fn marked_text(&mut self, s: &str, size: f32, bold: bool, color: u32) -> Div {
        let p = self.probe(format!("text:{s}"));
        self.text(s.to_string(), size, bold, color).child(p)
    }

    /// A button as Solfege's `button` widget makes it.
    fn button(&mut self, id: &'static str, content: AnyElement, ask: Option<Ask>, face: u32, over: u32) -> gpui::Stateful<Div> {
        let p = self.probe_with_border(format!("button:{id}"), 1.);
        let on_ask = self.on_ask.clone();
        let enabled = ask.is_some();
        self.row()
            .id(id)
            .justify_center()
            .items_center()
            .gap(px(8.))
            .px(px(16.))
            .py(px(8.))
            .rounded(px(RADIUS))
            .border_1()
            .border_color(rgb(LINE))
            .bg(rgb(if enabled { face } else { OFF }))
            .occlude()
            .when(enabled, |d| d.hover(move |s| s.bg(rgb(over))).active(|s| s.bg(rgb(DOWN))))
            .when_some(ask, move |d, ask| d.on_click(move |_, _, cx| on_ask(ask, cx)))
            .child(content)
            .child(p)
    }
    fn caption_button(&mut self, label: &'static str, ask: Ask) -> gpui::Stateful<Div> {
        let t = self.text(label, 16., false, PAPER).flex_shrink(1.).into_any_element();
        self.button(label, t, Some(ask), FACE, OVER)
    }

    fn key(&mut self, name: &str) -> Div {
        let t = self.text(name.to_string(), 11., false, PAPER);
        self.b()
            .px(px(6.))
            .py(px(1.))
            .rounded(px(3.))
            .border_1()
            .border_color(rgb(0x5a6678))
            .bg(rgb(KEY))
            .occlude()
            .child(t)
    }

    pub(crate) fn root(&mut self) -> Div {
        let mode = self.game.mode;
        let mut root = self.b().size_full();
        if mode != Mode::Title {
            root = root.child(self.hud());
        }
        match mode {
            Mode::Title => root = root.child(self.title()),
            Mode::Over | Mode::Dawn => root = root.child(self.result(mode == Mode::Dawn)),
            Mode::Paused => root = root.child(self.paused()),
            Mode::Playing => {}
        }
        root
    }

    fn full(&mut self) -> Div {
        self.b().absolute().inset_0()
    }

    // ---- Battle ----
    fn hud(&mut self) -> Div {
        let mut over = self.full();
        for i in 0..TAGS {
            if self.game.tags[i].name != 0 {
                over = over.child(self.tag(i));
            }
        }
        for i in 0..HITS {
            if self.game.hits[i].n != 0 {
                over = over.child(self.number(i));
            }
        }
        let (v, c, l, s) = (self.vitals(), self.clock(), self.log(), self.skills());
        self.full().child(over).child(v).child(c).child(l).child(s)
    }

    fn tag(&mut self, i: usize) -> Div {
        let t = self.game.tags[i];
        let name = self.text(NAMES[t.name as usize], 12., false, PAPER);
        let bar = self.b().h_full().rounded(px(1.)).bg(rgb(BLOOD)).w(relative(t.hp as f32 / 100.));
        let well = self
            .b()
            .w(px(44.))
            .h(px(5.))
            .rounded(px(2.))
            .bg(rgba(0x000000b0))
            .p(px(1.))
            .child(bar);
        self.b()
            .absolute()
            .w(px(96.))
            .ml(px(-48.))
            .items_center()
            .gap(px(2.))
            .left(px(t.x as f32))
            .top(px(t.y as f32))
            .child(name)
            .child(well)
    }

    fn number(&mut self, i: usize) -> Div {
        let h = self.game.hits[i];
        let v = h.n.abs();
        let size = if h.n >= 20 || h.n <= -10 { 24. } else { 16. };
        let color = if h.n < 0 { BLOOD } else if h.n >= 20 { AMBER } else { PAPER };
        self.text(v.to_string(), size, true, color)
            .absolute()
            .w(px(60.))
            .ml(px(-30.))
            .text_center()
            .left(px(h.x as f32))
            .top(px(h.y as f32))
            .opacity(h.alpha as f32 / 100.)
    }

    fn gauge(&mut self, ratio: f32, color: u32, tall: f32) -> Div {
        let fill = self.b().h_full().rounded(px(2.)).bg(rgb(color)).w(relative(ratio));
        self.b()
            .h(px(tall))
            .p(px(2.))
            .rounded(px(4.))
            .bg(rgba(0x000000a0))
            .border_1()
            .border_color(rgb(LINE))
            .occlude()
            .child(fill)
    }

    fn panel(&mut self) -> Div {
        self.b()
            .bg(rgba(PANEL))
            .border_1()
            .border_color(rgb(LINE))
            .rounded(px(RADIUS))
            .p(px(16.))
            .gap(px(12.))
            .occlude()
    }

    fn vitals(&mut self) -> Div {
        let s = &self.game.sim;
        let (hp, fire) = (s.hp, s.fire);
        let a = self.marked_text("守り手", 14., true, PAPER);
        let b = self.text(format!("HP {hp} / {}", crate::sim::MAX_HP), 13., false, PAPER);
        let r1 = self.row().justify_between().items_baseline().child(a).child(b);
        let g1 = self.gauge(hp as f32 / crate::sim::MAX_HP as f32, if hp <= 30 { BLOOD } else { LEAF }, 14.);
        let c = self.marked_text("かがり火", 14., true, PAPER);
        let d = self.text(format!("{fire}%"), 13., false, PAPER);
        let r2 = self.row().justify_between().items_baseline().child(c).child(d);
        let g2 = self.gauge(fire as f32 / 100., if fire <= 30 { EMBER } else { AMBER }, 10.);
        self.panel()
            .absolute()
            .left(px(16.))
            .top(px(16.))
            .w(px(232.))
            .p(px(12.))
            .gap(px(6.))
            .child(r1)
            .child(g1)
            .child(r2)
            .child(g2)
    }

    fn clock(&mut self) -> Div {
        let rest = (self.game.sim.left + 59) / 60;
        let a = self.marked_text("夜明けまで", 12., false, FAINT);
        let t = self.text(format!("{}:{}{}", rest / 60, rest % 60 / 10, rest % 10), 32., true, PAPER);
        let r = self.row().items_baseline().child(t);
        let score = self.text(format!("{} 点", grouped(self.game.sim.score)), 15., false, AMBER);
        self.b()
            .absolute()
            .top(px(14.))
            .left(px(260.))
            .right(px(260.))
            .items_center()
            .gap(px(0.))
            .child(a)
            .child(r)
            .child(score)
    }

    fn log(&mut self) -> Div {
        let mut col = self
            .b()
            .absolute()
            .left(px(16.))
            .bottom(px(16.))
            .w(px(300.))
            .gap(px(4.))
            .items_start();
        for n in &self.game.notices {
            let t = self.text(n.text.clone(), 13., false, PAPER);
            let item = self
                .b()
                .px(px(10.))
                .py(px(4.))
                .rounded(px(4.))
                .bg(rgba(0x0c1016b0))
                .occlude()
                .child(t);
            col = col.child(item);
        }
        col
    }

    fn skills(&mut self) -> Div {
        let charge = self.game.sim.charge * 100 / crate::sim::FLARE_STEPS;
        let ready = charge >= 100;
        let k = self.key("Space");
        let pct = self.text(format!("{charge}%"), 13., false, PAPER);
        let top = self.row().justify_between().items_center().child(k).child(pct);
        let name = self.text("はらい火", 15., true, if ready { PAPER } else { FAINT });
        let fill = self.b().h_full().rounded(px(4.)).bg(rgb(AMBER)).w(relative(charge as f32 / 100.));
        let bar = self.b().h(px(4.)).rounded(px(4.)).bg(rgb(LINE)).child(fill);
        let body = self.b().w(px(100.)).gap(px(5.)).child(top).child(name).child(bar).into_any_element();
        let button = self
            .button("はらい火", body, ready.then_some(Ask::Flare), FACE, OVER)
            .px(px(12.));
        self.row()
            .absolute()
            .bottom(px(16.))
            .right(px(16.))
            .gap(px(10.))
            .child(button)
    }

    // ---- Title ----
    fn screen(&mut self, shade: u32) -> Div {
        self.full().bg(rgba(shade)).occlude()
    }

    fn title(&mut self) -> Div {
        // Solfege spaces the two letters 14 px apart (letterSpacing); GPUI has no
        // letter spacing, so the letters are two texts with the same gap.
        let p = self.probe("text:灯守".into());
        let l1 = self.text("灯", 92., true, PAPER);
        let l2 = self.text("守", 92., true, PAPER);
        let name = self.row().gap(px(14.)).child(l1).child(l2).child(p);
        let sub = self.marked_text("影の森で、かがり火を朝まで守る", 18., false, AMBER);
        let heading = self.b().gap(px(6.)).child(name).child(sub);
        let start = self
            .caption_button("はじめる", Ask::Start)
            .bg(rgb(0x8a5a1e))
            .hover(|s| s.bg(rgb(0xb0762a)));
        let quit = self.caption_button("終わる", Ask::Quit);
        let buttons = self.b().w(px(220.)).gap(px(10.)).child(start).child(quit);
        let mut legend = self
            .row()
            .absolute()
            .bottom(px(20.))
            .left(px(0.))
            .right(px(0.))
            .justify_center()
            .gap(px(20.));
        for (k, what) in [("WASD", "歩く"), ("クリック", "灯の玉"), ("Space", "はらい火"), ("Esc", "休む")] {
            let key = self.key(k);
            let t = if what == "はらい火" {
                self.text(what, 13., false, PAPER)
            } else {
                self.marked_text(what, 13., false, PAPER)
            };
            let item = self.row().gap(px(6.)).items_center().child(key).child(t);
            legend = legend.child(item);
        }
        self.screen(0x060a0e58)
            .items_start()
            .justify_center()
            .gap(px(28.))
            .pl(relative(0.09))
            .child(heading)
            .child(buttons)
            .child(legend)
    }

    // ---- Paused ----
    fn paused(&mut self) -> Div {
        let heading = self.marked_text("ひと休み", 24., true, PAPER).text_center().mb(px(6.));
        let a = self.caption_button("続ける", Ask::Resume);
        let b = self.caption_button("題名へ戻る", Ask::ToTitle);
        let c = self.caption_button("終わる", Ask::Quit);
        let menu = self.b().gap(px(10.)).child(heading).child(a).child(b).child(c);
        let panel = self.panel().w(px(400.)).max_w(relative(0.9)).child(menu);
        self.screen(0x00000099).justify_center().items_center().child(panel)
    }

    // ---- The end ----
    fn result(&mut self, won: bool) -> Div {
        let s = &self.game.sim;
        let (score, slain) = (s.score, s.slain);
        let head = if won { "夜が明けた" } else { "灯が消えた" };
        let heading = self.marked_text(head, 36., true, if won { AMBER } else { BLOOD }).text_center();
        let line = if won {
            "かがり火を守りきった。森に朝の光がもどる。"
        } else {
            "森は、また影のものになった。"
        };
        let body = self.text(line, 15., false, PAPER).text_center();
        let f1 = self.fact("得点", grouped(score));
        let f2 = self.fact("はらった影", slain.to_string());
        let again = self.caption_button("もう一度", Ask::Start).flex_1();
        let back = self.caption_button("題名へ戻る", Ask::ToTitle).flex_1();
        let row = self.row().gap(px(10.)).mt(px(4.)).child(again).child(back);
        let panel = self
            .panel()
            .w(px(380.))
            .gap(px(14.))
            .p(px(24.))
            .child(heading)
            .child(body)
            .child(f1)
            .child(f2)
            .child(row);
        self.screen(0x06090ca0).justify_center().items_center().child(panel)
    }

    fn fact(&mut self, name: &str, value: String) -> Div {
        let a = self.marked_text(name, 15., false, FAINT);
        let b = self.text(value, 20., true, PAPER);
        self.row().justify_between().items_baseline().child(a).child(b)
    }
}

/// 12345 -> "12,345" (Solfege's `grouped`).
pub(crate) fn grouped(v: i32) -> String {
    let s = v.abs().to_string();
    let mut out = String::new();
    for (i, c) in s.chars().enumerate() {
        if i > 0 && (s.len() - i) % 3 == 0 {
            out.push(',');
        }
        out.push(c);
    }
    if v < 0 { format!("-{out}") } else { out }
}

/// Paints the forest under the UI. Timed separately from the UI.
pub(crate) fn world(game: &Game, window: &mut Window, bounds: Bounds<Pixels>) {
    crate::scenery::paint(game, window, bounds);
}
