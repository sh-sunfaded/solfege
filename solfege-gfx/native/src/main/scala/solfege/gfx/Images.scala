package solfege.gfx

import scala.scalanative.unsafe.*

@extern
private object ImageShim:
  def slf_image_size(bytes: Ptr[Byte], len: CInt, w: Ptr[CInt], h: Ptr[CInt]): CInt = extern
  def slf_image_decode(bytes: Ptr[Byte], len: CInt, out: Ptr[Byte], w: CInt, h: CInt): CInt = extern
  def slf_image_error(): CString = extern

/** 画像ファイルの読み込み (stb_image)。 */
object Images:
  /** PNG を読む。 */
  def png(bytes: Array[Byte]): Either[String, ImageData] =
    val w = stackalloc[CInt]()
    val h = stackalloc[CInt]()
    if bytes.length == 0 then Left("中身がありません")
    else if ImageShim.slf_image_size(bytes.at(0), bytes.length, w, h) != 0 then Left(fromCString(ImageShim.slf_image_error()))
    else if (!w).toLong * !h * 4 > Int.MaxValue then Left("画像が大きすぎます")
    else
      val px = new Array[Byte](!w * !h * 4)
      if ImageShim.slf_image_decode(bytes.at(0), bytes.length, px.at(0), !w, !h) != 0 then Left(fromCString(ImageShim.slf_image_error()))
      else Right(ImageData(!w, !h, px))
