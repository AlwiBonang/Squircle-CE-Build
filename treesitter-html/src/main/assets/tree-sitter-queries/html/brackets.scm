; Bracket pairs for matching delimiters.
(start_tag
  "<" @editor.brackets.open
  ">" @editor.brackets.close)

(end_tag
  "</" @editor.brackets.open
  ">" @editor.brackets.close)

(self_closing_tag
  "<" @editor.brackets.open
  "/>" @editor.brackets.close)
