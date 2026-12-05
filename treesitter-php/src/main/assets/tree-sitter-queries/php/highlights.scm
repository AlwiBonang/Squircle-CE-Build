; Based on tree-sitter-php v0.23.11 queries/highlights.scm (MIT).
; Changes: sora-editor only evaluates #match?, so #eq? / #any-of? were rewritten
; as anchored #match? patterns (unknown predicates are silently ignored and would
; match every node). No (ERROR) capture on purpose, so incomplete code is not
; painted as an error while typing.

[
  (php_tag)
  "?>"
] @tag

; Keywords

[
  "and"
  "as"
  "break"
  "case"
  "catch"
  "class"
  "clone"
  "const"
  "continue"
  "declare"
  "default"
  "do"
  "echo"
  "else"
  "elseif"
  "enddeclare"
  "endfor"
  "endforeach"
  "endif"
  "endswitch"
  "endwhile"
  "enum"
  "exit"
  "extends"
  "finally"
  "fn"
  "for"
  "foreach"
  "function"
  "global"
  "goto"
  "if"
  "implements"
  "include"
  "include_once"
  "instanceof"
  "insteadof"
  "interface"
  "match"
  "namespace"
  "new"
  "or"
  "print"
  "require"
  "require_once"
  "return"
  "switch"
  "throw"
  "trait"
  "try"
  "use"
  "while"
  "xor"
  "yield"
  (abstract_modifier)
  (final_modifier)
  (readonly_modifier)
  (static_modifier)
  (visibility_modifier)
] @keyword

(yield_expression "from" @keyword)
(function_static_declaration "static" @keyword)

; Namespace

(namespace_definition
  name: (namespace_name
    (name) @module))

(namespace_name
  (name) @module)

(namespace_use_clause
  [
    (name) @type
    (qualified_name
      (name) @type)
    alias: (name) @type
  ])

(namespace_use_clause
  type: "function"
  [
    (name) @function
    (qualified_name
      (name) @function)
    alias: (name) @function
  ])

(namespace_use_clause
  type: "const"
  [
    (name) @constant
    (qualified_name
      (name) @constant)
    alias: (name) @constant
  ])

; Variables

(relative_scope) @type.builtin

; "$this" is left uncaptured on purpose so it keeps the plain text color
((variable_name (name) @variable)
 (#match? @variable "^(?!this$).+"))

(method_declaration name: (name) @constructor
  (#match? @constructor "^__construct$"))

(object_creation_expression [
  (name) @constructor
  (qualified_name (name) @constructor)
])

((name) @constant
 (#match? @constant "^_?[A-Z][A-Z\\d_]+$"))
((name) @constant.builtin
 (#match? @constant.builtin "^__[A-Z][A-Z\\d_]+__$"))
(const_declaration (const_element (name) @constant))

; Types

(primitive_type) @type.builtin
(cast_type) @type.builtin
(named_type [
  (name) @type
  (qualified_name (name) @type)
]) @type
(named_type (name) @type.builtin
  (#match? @type.builtin "^(static|self)$"))

; Functions

(array_creation_expression "array" @function.builtin)
(list_literal "list" @function.builtin)
(exit_statement "exit" @function.builtin "(")

(method_declaration
  name: (name) @function.method)

(function_call_expression
  function: [(qualified_name (name)) (name)] @function)

(scoped_call_expression
  name: (name) @function)

(member_call_expression
  name: (name) @function.method)

(function_definition
  name: (name) @function)

; Member

(property_element
  (variable_name (name) @property))

(member_access_expression
  name: (variable_name (name)) @property)
(member_access_expression
  name: (name) @property)

; Basic tokens
[
  (string)
  (string_content)
  (encapsed_string)
  (heredoc)
  (heredoc_body)
  (nowdoc_body)
] @string
(boolean) @constant.builtin
(null) @constant.builtin
(integer) @number
(float) @number
(comment) @comment

((name) @variable.builtin
 (#match? @variable.builtin "^this$"))

"$" @punctuation.variable

; Class references on the left of "::" (Foo::BAR, Foo::bar(), Foo::$baz)
(class_constant_access_expression
  .
  [
    (name) @type
    (qualified_name (name) @type)
  ])
(scoped_call_expression
  scope: [
    (name) @type
    (qualified_name (name) @type)
  ])
(scoped_property_access_expression
  scope: [
    (name) @type
    (qualified_name (name) @type)
  ])

; Declared type names (class Foo, interface Foo, trait Foo, enum Foo)
(class_declaration name: (name) @type.definition)
(interface_declaration name: (name) @type.definition)
(trait_declaration name: (name) @type.definition)
(enum_declaration name: (name) @type.definition)

; "use App\Core\Money;" -> only the last segment is a class name, the namespace prefix stays plain
(namespace_use_clause
  (qualified_name
    (namespace_name
      (name) @namespace.prefix)))
