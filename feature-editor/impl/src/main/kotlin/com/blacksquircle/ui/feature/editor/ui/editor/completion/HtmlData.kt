/*
 * Copyright Squircle CE contributors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.blacksquircle.ui.feature.editor.ui.editor.completion

internal class HtmlTag(val name: String, val description: String, val attributes: List<String>)

/** Tags, attributes and the values of enumerated attributes that the HTML completion knows. */
internal object HtmlData {

    val VOID = setOf(
        "area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr",
    )

    val BOOLEAN = setOf(
        "allowfullscreen", "async", "autofocus", "autoplay", "checked", "controls", "default", "defer", "disabled",
        "formnovalidate", "hidden", "inert", "ismap", "itemscope", "loop", "multiple", "muted", "nomodule",
        "novalidate", "open", "playsinline", "readonly", "required", "reversed", "selected",
    )

    val GLOBAL = listOf(
        "accesskey", "autocapitalize", "class", "contenteditable", "dir", "draggable", "enterkeyhint", "hidden", "id",
        "inert", "inputmode", "is", "lang", "nonce", "popover", "role", "slot", "spellcheck", "style", "tabindex",
        "title", "translate",
    )

    val ARIA = listOf(
        "aria-label", "aria-labelledby", "aria-describedby", "aria-hidden", "aria-expanded", "aria-controls",
        "aria-live", "aria-current", "aria-disabled", "aria-haspopup", "aria-selected", "aria-checked",
        "aria-pressed", "aria-modal", "aria-required", "aria-invalid",
    )

    val EVENTS = listOf(
        "onclick", "ondblclick", "onchange", "oninput", "onsubmit", "onreset", "oninvalid", "onselect", "onkeydown",
        "onkeyup", "onkeypress", "onfocus", "onblur", "onload", "onerror", "onmouseover", "onmouseout",
        "onmouseenter", "onmouseleave", "onmousedown", "onmouseup", "onmousemove", "oncontextmenu", "onscroll",
        "onresize", "onwheel", "ontouchstart", "ontouchend", "ontouchmove", "ondrag", "ondrop", "ondragover",
        "oncopy", "onpaste", "oncut",
    )

    /** Attributes whose value is the id of another element. */
    val ID_REFERENCES = setOf("for", "aria-labelledby", "aria-describedby", "aria-controls", "list", "form", "headers")

    // name|description|attributes
    private const val TAG_TABLE = """
html|The root element of the document|manifest xmlns
head|Metadata about the document|
title|Document title shown in the tab|
base|Base URL for relative links|href target
link|Link to an external resource, such as a stylesheet|href rel type media as crossorigin integrity hreflang sizes referrerpolicy
meta|Document metadata|name content charset http-equiv property
style|Embedded CSS|media type
script|Embedded or external script|src type async defer crossorigin integrity nomodule referrerpolicy
noscript|Content for browsers without scripting|
body|The visible content of the document|
section|A thematic grouping of content|
nav|Navigation links|
article|A self-contained composition|
aside|Content related to the surrounding content|
h1|Top level heading|
h2|Second level heading|
h3|Third level heading|
h4|Fourth level heading|
h5|Fifth level heading|
h6|Sixth level heading|
header|Introductory content|
footer|Footer of the nearest section|
main|The dominant content of the page|
address|Contact information|
p|A paragraph|
hr|A thematic break|
pre|Preformatted text|
blockquote|A block quotation|cite
ol|An ordered list|start reversed type
ul|An unordered list|
li|A list item|value
dl|A description list|
dt|A term in a description list|
dd|The description of a term|
figure|Self-contained content with an optional caption|
figcaption|Caption of a figure|
div|Generic block container|
a|A hyperlink|href download target rel hreflang type referrerpolicy ping
em|Emphasized text|
strong|Text of strong importance|
small|Side comments and small print|
s|Content that is no longer accurate|
cite|Title of a creative work|
q|An inline quotation|cite
abbr|An abbreviation|
code|A fragment of computer code|
var|A variable|
samp|Sample output|
kbd|Keyboard input|
sub|Subscript|
sup|Superscript|
i|Alternate voice or mood|
b|Text to draw attention to|
u|Unarticulated annotation|
mark|Highlighted text|
time|A date or time|datetime
data|Content with a machine-readable value|value
span|Generic inline container|
br|A line break|
wbr|A line break opportunity|
ins|Inserted text|cite datetime
del|Deleted text|cite datetime
picture|Container for multiple image sources|
source|A media source|src srcset sizes type media
img|An image|src alt width height srcset sizes loading decoding crossorigin usemap ismap referrerpolicy
iframe|A nested browsing context|src srcdoc name sandbox allow allowfullscreen width height loading referrerpolicy
embed|External content|src type width height
object|External resource|data type name width height
video|A video player|src poster preload autoplay loop muted controls playsinline width height crossorigin
audio|An audio player|src preload autoplay loop muted controls crossorigin
track|A text track for video or audio|src kind srclang label default
map|An image map|name
area|A clickable area of an image map|alt coords shape href target
canvas|A drawing surface|width height
svg|An inline SVG image|viewBox xmlns width height fill stroke
table|Tabular data|
caption|Title of a table|
colgroup|A group of table columns|span
col|A table column|span
thead|Table header rows|
tbody|Table body rows|
tfoot|Table footer rows|
tr|A table row|
td|A table data cell|colspan rowspan headers
th|A table header cell|colspan rowspan headers scope abbr
form|A form|action method enctype target novalidate autocomplete name accept-charset
label|A caption for a form control|for
input|A form control|type name value placeholder required disabled readonly checked min max step pattern maxlength minlength size multiple accept autocomplete autofocus list form src alt width height
button|A button|type name value disabled form formaction formmethod formtarget autofocus
select|A drop-down list|name multiple required disabled size autocomplete form
datalist|Predefined options for an input|
optgroup|A group of options|label disabled
option|An option of a select|value selected disabled label
textarea|A multi-line text input|name rows cols placeholder required disabled readonly maxlength minlength wrap autocomplete
output|The result of a calculation|for name form
progress|A progress bar|value max
meter|A scalar measurement|value min max low high optimum
fieldset|A group of form controls|disabled name form
legend|Caption of a fieldset|
details|A disclosure widget|open name
summary|Visible heading of details|
dialog|A dialog box|open
template|Content that is not rendered|
slot|A placeholder in a web component|name
menu|A list of commands|
"""

    // attribute@tags|values (tags is * for all)
    private const val VALUE_TABLE = """
type@input|text password email number tel url search date datetime-local month week time color range file hidden checkbox radio submit reset button image
type@button|submit reset button
type@script|module text/javascript importmap application/json
type@ol|1 a A i I
method@form|get post dialog
enctype@form|application/x-www-form-urlencoded multipart/form-data text/plain
target@a,area,form,base|_blank _self _parent _top
rel@a,area|nofollow noopener noreferrer external author license help next prev search tag bookmark alternate
rel@link|stylesheet icon preload prefetch preconnect dns-prefetch canonical alternate manifest modulepreload apple-touch-icon
as@link|script style font image fetch document audio video track worker
crossorigin@*|anonymous use-credentials
loading@img,iframe|lazy eager
decoding@img|async sync auto
preload@video,audio|none metadata auto
dir@*|ltr rtl auto
autocomplete@form,input,select,textarea|on off name email username new-password current-password one-time-code tel street-address postal-code country
inputmode@*|none text decimal numeric tel search email url
enterkeyhint@*|enter done go next previous search send
wrap@textarea|soft hard
scope@th|row col rowgroup colgroup
kind@track|subtitles captions descriptions chapters metadata
shape@area|rect circle poly default
sandbox@iframe|allow-forms allow-modals allow-popups allow-same-origin allow-scripts allow-top-navigation
contenteditable@*|true false plaintext-only
draggable@*|true false
spellcheck@*|true false
translate@*|yes no
popover@*|auto manual
referrerpolicy@*|no-referrer no-referrer-when-downgrade origin origin-when-cross-origin same-origin strict-origin strict-origin-when-cross-origin unsafe-url
name@meta|viewport description keywords author robots theme-color color-scheme generator
http-equiv@meta|content-type refresh x-ua-compatible content-security-policy default-style
charset@meta|UTF-8
lang@*|en id es fr de it pt nl ru ja ko zh ar hi tr
role@*|button link navigation main banner contentinfo complementary region article list listitem dialog alert tab tablist tabpanel menu menuitem search form img presentation
aria-live@*|off polite assertive
aria-current@*|page step location date time true false
aria-haspopup@*|menu listbox tree grid dialog true false
aria-hidden@*|true false
aria-expanded@*|true false
aria-selected@*|true false
aria-checked@*|true false mixed
aria-pressed@*|true false mixed
aria-disabled@*|true false
aria-required@*|true false
aria-invalid@*|true false
aria-modal@*|true false
"""

    val tags: List<HtmlTag> by lazy {
        TAG_TABLE.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.map { line ->
            val parts = line.split('|')
            HtmlTag(
                name = parts[0],
                description = parts.getOrElse(1) { "" },
                attributes = parts.getOrElse(2) { "" }.split(' ').filter { it.isNotEmpty() },
            )
        }.toList()
    }

    private val byName: Map<String, HtmlTag> by lazy { tags.associateBy { it.name } }

    private class ValueRule(val tags: Set<String>, val values: List<String>)

    private val values: Map<String, List<ValueRule>> by lazy {
        val out = HashMap<String, MutableList<ValueRule>>()
        for (line in VALUE_TABLE.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }) {
            val (key, list) = line.split('|', limit = 2)
            val attribute = key.substringBefore('@')
            val tagSet = key.substringAfter('@').split(',').toSet()
            out.getOrPut(attribute) { ArrayList() }.add(ValueRule(tagSet, list.split(' ').filter { it.isNotEmpty() }))
        }
        out
    }

    fun tag(name: String): HtmlTag? = byName[name]

    /** Attributes that belong to [tag] itself (not the global ones). */
    fun attributesOf(tag: String): List<String> = byName[tag]?.attributes.orEmpty()

    /** Known values of [attribute] on [tag]: a rule for the tag wins over the one for every tag. */
    fun valuesOf(tag: String, attribute: String): List<String> {
        val rules = values[attribute] ?: return emptyList()
        return (rules.firstOrNull { tag in it.tags } ?: rules.firstOrNull { "*" in it.tags })?.values.orEmpty()
    }
}
