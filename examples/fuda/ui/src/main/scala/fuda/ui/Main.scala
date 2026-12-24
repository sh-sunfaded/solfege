package fuda.ui

import fuda.Contract.Scene
import solfege.ir.*
import solfege.ui.*

import Look.{*, given}

/** 見本のゲーム「祓い札」の画面。旅の中身はゲームが持ち、ここは見せることと、したいことを届けることだけをする。 */
object Main extends SolfegeApp:
  def view(): Element =
    val d       = Desk()
    val screens = Screens(d)
    box(
      width := 100.pct, height := 100.pct, overflow := Overflow.Hidden,
      scenery(d),
      switch(d.scene) { s =>
        if s == Scene.Title.ordinal then screens.title
        else if s == Scene.Battle.ordinal then Field(d).view
        else if s == Scene.Reward.ordinal then screens.reward
        else screens.ending(s == Scene.Dawn.ordinal)
      },
      screens.paused, d.hints.view
    )

  /** 後ろの景色。先へ進むほど月夜の色が変わり、最後の妖をはらうと夜が明ける。 */
  private def scenery(d: Desk): Element =
    def view(atlas: String, mods: Mod[Props.ImageKind]*): Element = picture(
      atlas, 0f, 0f, 1280f, 720f, position := Position.Absolute,
      left <-- d.across(0f).map(_.px), top <-- d.down(0f).map(_.px), width <-- d.zoom.map(k => (k * 1280f).px), height <-- d.zoom.map(k => (k * 720f).px), style(mods*)
    )
    val hue = d.scene.combineWith(d.stage) { (s, i) =>
      if s == Scene.Title.ordinal then Color.White
      else i match
        case 0 => Color.White
        case 1 => Color.rgb(0xa8d0ff)
        case 2 => Color.rgb(0xe0b8ff)
        case 3 => Color.rgb(0xa8f0c8)
        case _ => Color.rgb(0xffa898)
    }
    box(
      full, view("night", imageTint <-- hue, imageTint.transition(900)),
      view("dawn", opacity <-- d.scene.map(s => if s == Scene.Dawn.ordinal then 1f else 0f), opacity.transition(1600))
    )
