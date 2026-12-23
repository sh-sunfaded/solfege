package solfege.i5

import solfege.kit.*

object Main:
  def main(raw: Array[String]): Unit =
    val args = Args(raw)
    args.positional match
      case Vector("layout", files*) => files.foreach(Cases.run)
      case Vector("same") => Same.run(args.int("from", 0), args.int("worlds", 400))
      case Vector("faults") => Faults.run()
      case Vector("record", file) => Cases.record(file)
      case Vector("prune", file) => Cases.prune(file)
      case _ => sys.exit(2)
    Check.finish()
