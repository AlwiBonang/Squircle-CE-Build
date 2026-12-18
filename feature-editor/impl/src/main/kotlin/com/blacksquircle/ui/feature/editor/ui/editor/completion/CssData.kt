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

/** A function that can be used in a value: `rgb(0 0 0)`. [snippet] is the text that is inserted. */
internal class CssFunction(val name: String, val snippet: String, val detail: String)

/** Properties, values, selectors and at-rules that the CSS completion knows. */
internal object CssData {

    /** Keywords that every property accepts. */
    val GLOBAL = listOf("inherit", "initial", "unset", "revert", "revert-layer")

    val LENGTH_UNITS = listOf(
        "px", "rem", "em", "%", "vh", "vw", "dvh", "svh", "lvh", "vmin", "vmax", "ch", "ex", "fr", "cm", "mm", "in", "pt", "pc",
    )
    val TIME_UNITS = listOf("s", "ms")
    val ANGLE_UNITS = listOf("deg", "rad", "turn", "grad")

    /** Named colors, separated by white space. */
    private const val COLOR_TABLE = """
aliceblue antiquewhite aqua aquamarine azure beige bisque black blanchedalmond blue blueviolet brown burlywood
cadetblue chartreuse chocolate coral cornflowerblue cornsilk crimson cyan darkblue darkcyan darkgoldenrod darkgray
darkgreen darkgrey darkkhaki darkmagenta darkolivegreen darkorange darkorchid darkred darksalmon darkseagreen
darkslateblue darkslategray darkslategrey darkturquoise darkviolet deeppink deepskyblue dimgray dimgrey dodgerblue
firebrick floralwhite forestgreen fuchsia gainsboro ghostwhite gold goldenrod gray green greenyellow grey honeydew
hotpink indianred indigo ivory khaki lavender lavenderblush lawngreen lemonchiffon lightblue lightcoral lightcyan
lightgoldenrodyellow lightgray lightgreen lightgrey lightpink lightsalmon lightseagreen lightskyblue lightslategray
lightslategrey lightsteelblue lightyellow lime limegreen linen magenta maroon mediumaquamarine mediumblue
mediumorchid mediumpurple mediumseagreen mediumslateblue mediumspringgreen mediumturquoise mediumvioletred
midnightblue mintcream mistyrose moccasin navajowhite navy oldlace olive olivedrab orange orangered orchid
palegoldenrod palegreen paleturquoise palevioletred papayawhip peachpuff peru pink plum powderblue purple
rebeccapurple red rosybrown royalblue saddlebrown salmon sandybrown seagreen seashell sienna silver skyblue
slateblue slategray slategrey snow springgreen steelblue tan teal thistle tomato turquoise violet wheat white
whitesmoke yellow yellowgreen transparent currentcolor
"""

    val colors: List<String> by lazy { COLOR_TABLE.split(' ', '\n').filter { it.isNotEmpty() } }

    /** name|snippet|description (all the function tables) */
    private const val FUNCTION_TABLE = """
var|var(--${'$'}{1:name})|Value of a custom property
calc|calc(${'$'}{1:100%} - ${'$'}{2:10px})|Calculation
min|min(${'$'}{1:100%}, ${'$'}{2:600px})|Smallest of the values
max|max(${'$'}{1:100%}, ${'$'}{2:600px})|Largest of the values
clamp|clamp(${'$'}{1:1rem}, ${'$'}{2:2.5vw}, ${'$'}{3:2rem})|Value held between a minimum and a maximum
env|env(${'$'}{1:safe-area-inset-top})|Value of an environment variable
attr|attr(${'$'}{1:data-label})|Value of an attribute of the element
"""

    private const val COLOR_FUNCTION_TABLE = """
rgb|rgb(${'$'}{1:0} ${'$'}{2:0} ${'$'}{3:0})|Red, green and blue
rgba|rgba(${'$'}{1:0}, ${'$'}{2:0}, ${'$'}{3:0}, ${'$'}{4:1})|Red, green, blue and alpha
hsl|hsl(${'$'}{1:0} ${'$'}{2:0%} ${'$'}{3:0%})|Hue, saturation and lightness
hsla|hsla(${'$'}{1:0}, ${'$'}{2:0%}, ${'$'}{3:0%}, ${'$'}{4:1})|Hue, saturation, lightness and alpha
hwb|hwb(${'$'}{1:0} ${'$'}{2:0%} ${'$'}{3:0%})|Hue, whiteness and blackness
lab|lab(${'$'}{1:50%} ${'$'}{2:0} ${'$'}{3:0})|CIE Lab color
lch|lch(${'$'}{1:50%} ${'$'}{2:0} ${'$'}{3:0})|CIE LCH color
oklab|oklab(${'$'}{1:50%} ${'$'}{2:0} ${'$'}{3:0})|Oklab color
oklch|oklch(${'$'}{1:50%} ${'$'}{2:0} ${'$'}{3:0})|Oklch color
color-mix|color-mix(in ${'$'}{1:srgb}, ${'$'}{2:red} ${'$'}{3:50%}, ${'$'}{4:blue})|Mix of two colors
light-dark|light-dark(${'$'}{1:white}, ${'$'}{2:black})|Color for the light or the dark scheme
"""

    private const val IMAGE_FUNCTION_TABLE = """
url|url("${'$'}{1}")|Image or file
linear-gradient|linear-gradient(${'$'}{1:to right}, ${'$'}{2:#000}, ${'$'}{3:#fff})|Linear gradient
radial-gradient|radial-gradient(${'$'}{1:circle}, ${'$'}{2:#000}, ${'$'}{3:#fff})|Radial gradient
conic-gradient|conic-gradient(${'$'}{1:from 0deg}, ${'$'}{2:#000}, ${'$'}{3:#fff})|Conic gradient
repeating-linear-gradient|repeating-linear-gradient(${'$'}{1:45deg}, ${'$'}{2:#000} 0 10px, ${'$'}{3:#fff} 10px 20px)|Repeating linear gradient
repeating-radial-gradient|repeating-radial-gradient(${'$'}{1:circle}, ${'$'}{2:#000} 0 10px, ${'$'}{3:#fff} 10px 20px)|Repeating radial gradient
image-set|image-set("${'$'}{1:image.png}" 1x, "${'$'}{2:image-2x.png}" 2x)|Image for different resolutions
"""

    private const val TRANSFORM_FUNCTION_TABLE = """
translate|translate(${'$'}{1:0}, ${'$'}{2:0})|Moves the element
translateX|translateX(${'$'}{1:0})|Moves the element horizontally
translateY|translateY(${'$'}{1:0})|Moves the element vertically
translateZ|translateZ(${'$'}{1:0})|Moves the element along the z axis
translate3d|translate3d(${'$'}{1:0}, ${'$'}{2:0}, ${'$'}{3:0})|Moves the element in 3D
rotate|rotate(${'$'}{1:45deg})|Rotates the element
rotateX|rotateX(${'$'}{1:45deg})|Rotates around the x axis
rotateY|rotateY(${'$'}{1:45deg})|Rotates around the y axis
rotateZ|rotateZ(${'$'}{1:45deg})|Rotates around the z axis
rotate3d|rotate3d(${'$'}{1:1}, ${'$'}{2:1}, ${'$'}{3:1}, ${'$'}{4:45deg})|Rotates around a vector
scale|scale(${'$'}{1:1})|Resizes the element
scaleX|scaleX(${'$'}{1:1})|Resizes horizontally
scaleY|scaleY(${'$'}{1:1})|Resizes vertically
scale3d|scale3d(${'$'}{1:1}, ${'$'}{2:1}, ${'$'}{3:1})|Resizes in 3D
skew|skew(${'$'}{1:10deg}, ${'$'}{2:0})|Skews the element
skewX|skewX(${'$'}{1:10deg})|Skews horizontally
skewY|skewY(${'$'}{1:10deg})|Skews vertically
matrix|matrix(${'$'}{1:1}, ${'$'}{2:0}, ${'$'}{3:0}, ${'$'}{4:1}, ${'$'}{5:0}, ${'$'}{6:0})|2D transformation matrix
perspective|perspective(${'$'}{1:500px})|Perspective distance
"""

    private const val FILTER_FUNCTION_TABLE = """
blur|blur(${'$'}{1:4px})|Blurs the element
brightness|brightness(${'$'}{1:1.2})|Changes the brightness
contrast|contrast(${'$'}{1:1.2})|Changes the contrast
drop-shadow|drop-shadow(${'$'}{1:0} ${'$'}{2:4px} ${'$'}{3:8px} ${'$'}{4:rgba(0, 0, 0, 0.3)})|Shadow that follows the shape
grayscale|grayscale(${'$'}{1:100%})|Converts to grayscale
hue-rotate|hue-rotate(${'$'}{1:90deg})|Rotates the hue
invert|invert(${'$'}{1:100%})|Inverts the colors
opacity|opacity(${'$'}{1:50%})|Changes the opacity
saturate|saturate(${'$'}{1:1.5})|Changes the saturation
sepia|sepia(${'$'}{1:100%})|Converts to sepia
"""

    private const val EASING_FUNCTION_TABLE = """
cubic-bezier|cubic-bezier(${'$'}{1:0.4}, ${'$'}{2:0}, ${'$'}{3:0.2}, ${'$'}{4:1})|Custom easing curve
steps|steps(${'$'}{1:4}, ${'$'}{2:end})|Stepped easing
"""

    private const val GRID_FUNCTION_TABLE = """
repeat|repeat(${'$'}{1:auto-fill}, ${'$'}{2:minmax(200px, 1fr)})|Repeated tracks
minmax|minmax(${'$'}{1:0}, ${'$'}{2:1fr})|Track size range
fit-content|fit-content(${'$'}{1:200px})|Size that fits the content up to a limit
"""

    private fun parseFunctions(table: String): List<CssFunction> {
        return table.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.map {
            val parts = it.split('|')
            CssFunction(parts[0], parts[1], parts.getOrElse(2) { "" })
        }.toList()
    }

    val commonFunctions: List<CssFunction> by lazy { parseFunctions(FUNCTION_TABLE) }
    val colorFunctions: List<CssFunction> by lazy { parseFunctions(COLOR_FUNCTION_TABLE) }
    val imageFunctions: List<CssFunction> by lazy { parseFunctions(IMAGE_FUNCTION_TABLE) }
    val transformFunctions: List<CssFunction> by lazy { parseFunctions(TRANSFORM_FUNCTION_TABLE) }
    val filterFunctions: List<CssFunction> by lazy { parseFunctions(FILTER_FUNCTION_TABLE) }
    val easingFunctions: List<CssFunction> by lazy { parseFunctions(EASING_FUNCTION_TABLE) }
    val gridFunctions: List<CssFunction> by lazy { parseFunctions(GRID_FUNCTION_TABLE) }

    private const val EASING_KEYWORDS = "ease ease-in ease-out ease-in-out linear step-start step-end"
    private const val BORDER_STYLES = "none hidden solid dashed dotted double groove ridge inset outset"
    private const val FONT_FAMILIES =
        "serif sans-serif monospace cursive fantasy system-ui ui-sans-serif ui-serif ui-monospace ui-rounded emoji math " +
            "Arial Helvetica Georgia Verdana Tahoma Roboto Inter Menlo Consolas"
    private const val SHADOW_KEYWORDS = "none inset"

    /*
     * property|values. A value that starts with `@` is a group:
     * @color, @image, @transform, @filter, @easing, @grid, @properties (names of properties),
     * @time, @angle (units that follow a number) and @number (a plain number is the usual value: no units are offered).
     * `%s` in the name stands for top, right, bottom and left.
     */
    private const val PROPERTY_TABLE = """
accent-color|auto @color
align-content|normal start end center flex-start flex-end space-between space-around space-evenly stretch baseline
align-items|normal start end center flex-start flex-end self-start self-end baseline stretch
align-self|auto normal start end center flex-start flex-end self-start self-end baseline stretch
all|
animation|none infinite alternate alternate-reverse normal reverse forwards backwards both running paused $EASING_KEYWORDS @easing @time
animation-delay|@time
animation-direction|normal reverse alternate alternate-reverse
animation-duration|@time
animation-fill-mode|none forwards backwards both
animation-iteration-count|infinite @number
animation-name|none
animation-play-state|running paused
animation-timing-function|$EASING_KEYWORDS @easing
appearance|none auto
aspect-ratio|auto 1/1 4/3 16/9 @number
backdrop-filter|none @filter
backface-visibility|visible hidden
background|none transparent @color @image repeat no-repeat repeat-x repeat-y space round fixed scroll local center top bottom left right cover contain border-box padding-box content-box
background-attachment|scroll fixed local
background-blend-mode|normal multiply screen overlay darken lighten color-dodge color-burn hard-light soft-light difference exclusion hue saturation color luminosity
background-clip|border-box padding-box content-box text
background-color|@color
background-image|none @image
background-origin|border-box padding-box content-box
background-position|center top bottom left right
background-position-x|center left right
background-position-y|center top bottom
background-repeat|repeat no-repeat repeat-x repeat-y space round
background-size|auto cover contain
block-size|auto min-content max-content fit-content
border|$BORDER_STYLES thin medium thick @color
border-%s|$BORDER_STYLES thin medium thick @color
border-%s-color|@color
border-%s-style|$BORDER_STYLES
border-%s-width|thin medium thick
border-collapse|collapse separate
border-color|@color
border-image|none @image
border-radius|
border-spacing|
border-style|$BORDER_STYLES
border-width|thin medium thick
border-top-left-radius|
border-top-right-radius|
border-bottom-left-radius|
border-bottom-right-radius|
border-block|$BORDER_STYLES thin medium thick @color
border-inline|$BORDER_STYLES thin medium thick @color
bottom|auto
box-decoration-break|slice clone
box-shadow|$SHADOW_KEYWORDS @color
box-sizing|border-box content-box
break-after|auto avoid always all avoid-page page left right recto verso avoid-column column
break-before|auto avoid always all avoid-page page left right recto verso avoid-column column
break-inside|auto avoid avoid-page avoid-column
caption-side|top bottom
caret-color|auto @color
clear|none left right both inline-start inline-end
clip-path|none margin-box border-box padding-box content-box fill-box stroke-box view-box circle() ellipse() inset() polygon() path()
color|@color
color-scheme|normal light dark only
column-count|auto @number
column-fill|balance auto
column-gap|normal
column-rule|$BORDER_STYLES thin medium thick @color
column-span|none all
column-width|auto
columns|auto
contain|none strict content size layout style paint inline-size
container|none
container-name|none
container-type|normal size inline-size
content|normal none open-quote close-quote no-open-quote no-close-quote counter() attr()
content-visibility|visible auto hidden
counter-increment|none
counter-reset|none
cursor|auto default none context-menu help pointer progress wait cell crosshair text vertical-text alias copy move no-drop not-allowed grab grabbing all-scroll col-resize row-resize n-resize e-resize s-resize w-resize ne-resize nw-resize se-resize sw-resize ew-resize ns-resize nesw-resize nwse-resize zoom-in zoom-out
direction|ltr rtl
display|none block inline inline-block flex inline-flex grid inline-grid flow-root contents table inline-table table-row table-cell table-column table-caption table-row-group table-header-group table-footer-group list-item ruby
empty-cells|show hide
fill|none @color
fill-opacity|@number
filter|none @filter
flex|none auto initial @number
flex-basis|auto content fit-content max-content min-content
flex-direction|row row-reverse column column-reverse
flex-flow|row row-reverse column column-reverse wrap nowrap wrap-reverse
flex-grow|@number
flex-shrink|@number
flex-wrap|nowrap wrap wrap-reverse
float|none left right inline-start inline-end
font|normal italic oblique bold bolder lighter small-caps caption icon menu message-box small-caption status-bar xx-small x-small small medium large x-large xx-large $FONT_FAMILIES
font-display|auto block swap fallback optional
font-family|$FONT_FAMILIES
font-feature-settings|normal
font-kerning|auto normal none
font-optical-sizing|auto none
font-size|xx-small x-small small medium large x-large xx-large xxx-large larger smaller math
font-stretch|normal ultra-condensed extra-condensed condensed semi-condensed semi-expanded expanded extra-expanded ultra-expanded
font-style|normal italic oblique
font-variant|normal small-caps all-small-caps
font-variant-numeric|normal tabular-nums lining-nums oldstyle-nums slashed-zero ordinal diagonal-fractions stacked-fractions proportional-nums
font-variation-settings|normal
font-weight|normal bold bolder lighter 100 200 300 400 500 600 700 800 900 @number
gap|normal
grid|none
grid-area|auto
grid-auto-columns|auto min-content max-content @grid
grid-auto-flow|row column dense row dense column dense
grid-auto-rows|auto min-content max-content @grid
grid-column|auto span
grid-column-end|auto span
grid-column-start|auto span
grid-gap|normal
grid-row|auto span
grid-row-end|auto span
grid-row-start|auto span
grid-template|none
grid-template-areas|none
grid-template-columns|none subgrid masonry auto min-content max-content @grid
grid-template-rows|none subgrid masonry auto min-content max-content @grid
hanging-punctuation|none first last force-end allow-end
height|auto min-content max-content fit-content stretch
hyphens|none manual auto
image-rendering|auto crisp-edges pixelated smooth high-quality
inline-size|auto min-content max-content fit-content
inset|auto
inset-block|auto
inset-inline|auto
isolation|auto isolate
justify-content|normal start end center flex-start flex-end left right space-between space-around space-evenly stretch
justify-items|normal start end center flex-start flex-end self-start self-end left right baseline stretch legacy
justify-self|auto normal start end center flex-start flex-end self-start self-end left right baseline stretch
left|auto
letter-spacing|normal
line-break|auto loose normal strict anywhere
line-height|normal @number
list-style|none disc circle square decimal decimal-leading-zero lower-roman upper-roman lower-alpha upper-alpha lower-latin upper-latin inside outside @image
list-style-image|none @image
list-style-position|inside outside
list-style-type|none disc circle square decimal decimal-leading-zero lower-roman upper-roman lower-alpha upper-alpha lower-latin upper-latin lower-greek
margin|auto
margin-%s|auto
margin-block|auto
margin-block-end|auto
margin-block-start|auto
margin-inline|auto
margin-inline-end|auto
margin-inline-start|auto
mask|none @image
mask-image|none @image
mask-position|center top bottom left right
mask-repeat|repeat no-repeat repeat-x repeat-y space round
mask-size|auto cover contain
max-block-size|none min-content max-content fit-content
max-height|none min-content max-content fit-content stretch
max-inline-size|none min-content max-content fit-content
max-width|none min-content max-content fit-content stretch
min-block-size|auto min-content max-content fit-content
min-height|auto min-content max-content fit-content stretch
min-inline-size|auto min-content max-content fit-content
min-width|auto min-content max-content fit-content stretch
mix-blend-mode|normal multiply screen overlay darken lighten color-dodge color-burn hard-light soft-light difference exclusion hue saturation color luminosity plus-lighter
object-fit|fill contain cover none scale-down
object-position|center top bottom left right
offset|none
opacity|@number
order|@number
orphans|@number
outline|none auto $BORDER_STYLES thin medium thick @color
outline-color|invert @color
outline-offset|
outline-style|auto $BORDER_STYLES
outline-width|thin medium thick
overflow|visible hidden clip scroll auto
overflow-anchor|auto none
overflow-wrap|normal break-word anywhere
overflow-x|visible hidden clip scroll auto
overflow-y|visible hidden clip scroll auto
overscroll-behavior|auto contain none
overscroll-behavior-x|auto contain none
overscroll-behavior-y|auto contain none
padding|
padding-%s|
padding-block|
padding-block-end|
padding-block-start|
padding-inline|
padding-inline-end|
padding-inline-start|
page-break-after|auto always avoid left right
page-break-before|auto always avoid left right
page-break-inside|auto avoid
paint-order|normal fill stroke markers
perspective|none
perspective-origin|center top bottom left right
place-content|center start end flex-start flex-end space-between space-around space-evenly stretch baseline
place-items|center start end flex-start flex-end self-start self-end baseline stretch
place-self|auto center start end flex-start flex-end self-start self-end baseline stretch
pointer-events|auto none visiblePainted visibleFill visibleStroke visible painted fill stroke all
position|static relative absolute fixed sticky
quotes|auto none
resize|none both horizontal vertical block inline
right|auto
rotate|none @angle
row-gap|normal
scale|none @number
scroll-behavior|auto smooth
scroll-margin|
scroll-padding|
scroll-snap-align|none start end center
scroll-snap-stop|normal always
scroll-snap-type|none x y block inline both mandatory proximity
scrollbar-color|auto @color
scrollbar-gutter|auto stable both-edges
scrollbar-width|auto thin none
shape-outside|none margin-box border-box padding-box content-box
stroke|none @color
stroke-dasharray|none
stroke-dashoffset|
stroke-linecap|butt round square
stroke-linejoin|miter round bevel
stroke-opacity|@number
stroke-width|
tab-size|@number
table-layout|auto fixed
text-align|start end left right center justify justify-all match-parent
text-align-last|auto start end left right center justify match-parent
text-decoration|none underline overline line-through blink solid double dotted dashed wavy @color
text-decoration-color|@color
text-decoration-line|none underline overline line-through blink
text-decoration-style|solid double dotted dashed wavy
text-decoration-thickness|auto from-font
text-emphasis|none filled open dot circle double-circle triangle sesame @color
text-indent|each-line hanging
text-justify|auto inter-character inter-word none
text-orientation|mixed upright sideways
text-overflow|clip ellipsis
text-shadow|none @color
text-transform|none capitalize uppercase lowercase full-width full-size-kana
text-underline-offset|auto
text-underline-position|auto under left right
text-wrap|wrap nowrap balance pretty stable
top|auto
touch-action|auto none pan-x pan-left pan-right pan-y pan-up pan-down pinch-zoom manipulation
transform|none @transform
transform-box|content-box border-box fill-box stroke-box view-box
transform-origin|center top bottom left right
transform-style|flat preserve-3d
transition|none all $EASING_KEYWORDS @easing @time @properties
transition-behavior|normal allow-discrete
transition-delay|@time
transition-duration|@time
transition-property|none all @properties
transition-timing-function|$EASING_KEYWORDS @easing
translate|none
unicode-bidi|normal embed isolate bidi-override isolate-override plaintext
user-select|auto none text all contain
vertical-align|baseline sub super text-top text-bottom middle top bottom
view-transition-name|none
visibility|visible hidden collapse
white-space|normal nowrap pre pre-wrap pre-line break-spaces
widows|@number
width|auto min-content max-content fit-content stretch
will-change|auto scroll-position contents @properties
word-break|normal break-all keep-all break-word
word-spacing|normal
word-wrap|normal break-word anywhere
writing-mode|horizontal-tb vertical-rl vertical-lr
z-index|auto @number
zoom|normal reset @number
-webkit-appearance|none auto
-webkit-background-clip|text border-box padding-box content-box
-webkit-box-orient|horizontal vertical
-webkit-font-smoothing|auto none antialiased subpixel-antialiased
-webkit-line-clamp|none @number
-webkit-tap-highlight-color|@color
-webkit-text-fill-color|@color
-webkit-text-stroke|@color
-webkit-overflow-scrolling|auto touch
-moz-appearance|none auto
-moz-osx-font-smoothing|auto grayscale
"""

    class Spec(val values: List<String>, val groups: Set<String>)

    private val specs: Map<String, Spec> by lazy {
        val out = LinkedHashMap<String, Spec>()
        for (line in PROPERTY_TABLE.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }) {
            val name = line.substringBefore('|')
            val tokens = line.substringAfter('|').split(' ').filter { it.isNotEmpty() }
            val spec = Spec(tokens.filter { !it.startsWith("@") }, tokens.filter { it.startsWith("@") }.toSet())
            if ("%s" in name) {
                for (side in SIDES) out[name.replace("%s", side)] = spec
            } else {
                out[name] = spec
            }
        }
        out
    }

    private val SIDES = listOf("top", "right", "bottom", "left")

    /** Every property that is offered, in alphabetical order. */
    val properties: List<String> by lazy { specs.keys.sorted() }

    fun spec(property: String): Spec? = specs[property]

    /** Whether [name] looks like a property of CSS (as opposed to a nested selector such as `a:hover`). */
    fun isProperty(name: String): Boolean {
        return name in specs || name.startsWith("--") ||
            name.startsWith("-webkit-") || name.startsWith("-moz-") || name.startsWith("-ms-") || name.startsWith("-o-")
    }

    /** A name that ends with `()` takes arguments. */
    private const val PSEUDO_CLASS_TABLE = """
active
any-link
autofill
checked
default
defined
disabled
empty
enabled
first
first-child
first-of-type
focus
focus-visible
focus-within
fullscreen
has()
host
host()
hover
in-range
indeterminate
invalid
is()
lang()
last-child
last-of-type
left
link
modal
not()
nth-child()
nth-last-child()
nth-last-of-type()
nth-of-type()
only-child
only-of-type
optional
out-of-range
paused
placeholder-shown
playing
popover-open
read-only
read-write
required
right
root
scope
target
user-invalid
user-valid
valid
visited
where()
"""

    private const val PSEUDO_ELEMENT_TABLE = """
after
backdrop
before
cue
file-selector-button
first-letter
first-line
grammar-error
marker
part()
placeholder
selection
slotted()
spelling-error
target-text
view-transition
"""

    private fun names(table: String) = table.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()

    val pseudoClasses: List<String> by lazy { names(PSEUDO_CLASS_TABLE) }
    val pseudoElements: List<String> by lazy { names(PSEUDO_ELEMENT_TABLE) }

    /** name|snippet|description */
    private const val AT_RULE_TABLE = """
@charset|@charset "UTF-8";|Character encoding of the stylesheet
@container|@container ${'$'}{1:(min-width: 400px)} {\n\t${'$'}0\n}|Styles that depend on the size of a container
@font-face|@font-face {\n\tfont-family: "${'$'}{1:Name}";\n\tsrc: url("${'$'}{2:font.woff2}") format("woff2");\n\tfont-display: swap;\n}|A custom font
@import|@import url("${'$'}{1}");|Imports another stylesheet
@keyframes|@keyframes ${'$'}{1:name} {\n\tfrom {\n\t\t${'$'}2\n\t}\n\tto {\n\t\t${'$'}0\n\t}\n}|An animation
@layer|@layer ${'$'}{1:name} {\n\t${'$'}0\n}|A cascade layer
@media|@media ${'$'}{1:(min-width: 768px)} {\n\t${'$'}0\n}|Styles for a media query
@namespace|@namespace ${'$'}{1:svg} url("${'$'}{2:http://www.w3.org/2000/svg}");|XML namespace
@page|@page {\n\t${'$'}0\n}|Styles of printed pages
@property|@property --${'$'}{1:name} {\n\tsyntax: "<${'$'}{2:length}>";\n\tinherits: ${'$'}{3:false};\n\tinitial-value: ${'$'}{4:0};\n}|A registered custom property
@scope|@scope (${'$'}{1:.card}) {\n\t${'$'}0\n}|Styles limited to a part of the page
@starting-style|@starting-style {\n\t${'$'}0\n}|Styles an element starts a transition from
@supports|@supports (${'$'}{1:display: grid}) {\n\t${'$'}0\n}|Styles for browsers that support a feature
"""

    class AtRule(val name: String, val snippet: String, val description: String)

    val atRules: List<AtRule> by lazy {
        AT_RULE_TABLE.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.map {
            val parts = it.split('|')
            // The table holds `\n` and `\t` as two characters, so the lines stay readable.
            AtRule(parts[0], parts[1].replace("\\n", "\n").replace("\\t", "\t"), parts.getOrElse(2) { "" })
        }.toList()
    }

    val mediaTypes = listOf("all", "screen", "print", "and", "not", "only", "or")

    val mediaFeatures = listOf(
        "width", "min-width", "max-width", "height", "min-height", "max-height", "aspect-ratio", "min-aspect-ratio",
        "max-aspect-ratio", "orientation", "resolution", "min-resolution", "max-resolution", "hover", "any-hover",
        "pointer", "any-pointer", "prefers-color-scheme", "prefers-reduced-motion", "prefers-contrast",
        "prefers-reduced-transparency", "display-mode", "color", "color-gamut", "scripting", "update", "forced-colors",
        "inverted-colors", "container-type",
    )

    val keyframeSelectors = listOf("from", "to", "0%", "25%", "50%", "75%", "100%")

    /** Every attribute a tag can have, for `[attr]` selectors. */
    val attributes: List<String> by lazy {
        val all = LinkedHashSet<String>()
        all.addAll(HtmlData.GLOBAL)
        for (tag in HtmlData.tags) all.addAll(tag.attributes)
        all.addAll(HtmlData.ARIA)
        all.add("data-")
        all.toList().sorted()
    }
}
