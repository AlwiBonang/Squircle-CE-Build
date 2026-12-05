; Bracket pairs for matching delimiters.
(compound_statement
  "{" @editor.brackets.open
  "}" @editor.brackets.close)

(declaration_list
  "{" @editor.brackets.open
  "}" @editor.brackets.close)

(enum_declaration_list
  "{" @editor.brackets.open
  "}" @editor.brackets.close)

(switch_block
  "{" @editor.brackets.open
  "}" @editor.brackets.close)

(match_block
  "{" @editor.brackets.open
  "}" @editor.brackets.close)

(arguments
  "(" @editor.brackets.open
  ")" @editor.brackets.close)

(formal_parameters
  "(" @editor.brackets.open
  ")" @editor.brackets.close)

(array_creation_expression
  "[" @editor.brackets.open
  "]" @editor.brackets.close)
