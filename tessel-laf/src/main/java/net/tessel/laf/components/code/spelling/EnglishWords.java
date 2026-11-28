package net.tessel.laf.components.code.spelling;

/**
 * The built-in English word list: about two thousand common base forms (inflections such as plurals, -ed and
 * -ing are accepted by {@link EnglishMorphology}), the irregular forms, contractions and a vocabulary of
 * programming terms. Words are roughly ordered from common to rare; the order ranks suggestions.
 *
 * <p>It is a starter list for comments and strings, not a full dictionary: load a real one with
 * {@link DictionarySpellChecker#fromFile(java.nio.file.Path)} or
 * {@link DictionarySpellChecker#discover(java.util.Locale)}.</p>
 */
final class EnglishWords {

    private EnglishWords() {
    }

    /** Whitespace separated words; a word with a capital letter is only valid capitalized. */
    static final String COMMON = """
            the be to of and a in that have i it for not on with he as you do at this but his by from they we say her
            she or an will my one all would there their what so up out if about who get which go me when make can like
            time no just him know take people into year your good some could them see other than then now look only
            come its over think also back after use two how our work first well way even new want because any these
            give day most us is are was were been being has had does did done doing am said says made makes making
            went gone goes going got gets getting took taken takes taking came comes coming saw seen sees seeing knew
            known knows thought thinks gave given gives giving found finds finding told tells telling became becomes
            become left leaves leaving felt feels feeling brought brings bringing began begun begins beginning kept
            keeps keeping held holds holding wrote written writes writing stood stands standing heard hears hearing let
            lets letting meant means meaning set sets setting met meets meeting ran runs running paid pays paying sat
            sits sitting spoke spoken speaks speaking lay lies lying lain led leads leading read reads reading grew
            grown grows growing lost loses losing fell fallen falls falling sent sends sending built builds building
            understood understands understanding drew drawn draws drawing broke broken breaks breaking spent spends
            spending cut cuts cutting rose risen rises rising drove driven drives driving bought buys buying wore worn
            wears wearing chose chosen chooses choosing sought seeks seeking threw thrown throws throwing caught catches
            catching dealt deals dealing won wins winning forgot forgotten forgets forgetting sold sells selling taught
            teaches teaching fought fights fighting hid hidden hides hiding shot shoots shooting slept sleeps sleeping
            swam swum swims swimming sang sung sings singing flew flown flies flying ate eaten eats eating fed feeds
            feeding hung hangs hanging struck strikes striking shook shaken shakes shaking
            man men woman women child children person people life lives world school state family student group
            country problem hand part place case week company system program question government number night point
            home water room mother area money story fact month lot right study book eye job word business issue side
            kind head house service friend father power hour game line end member law car city community name president
            team minute idea kid body information parent face others level office door health art war history party
            result change morning reason research girl guy moment air teacher force education foot boy age policy
            everything process music market sense nation plan college interest death experience effect use class
            control care field development role effort rate heart drug show leader light voice wife police mind price
            report decision son view relationship town road arm difference value building action model season society
            tax director position player record paper space ground form event official matter center couple site
            project activity star table need court oil situation cost industry figure street image phone data picture
            practice piece land product doctor wall patient worker news test movie north love support technology
            step baby computer type attention film tree source organization hair window culture chance brother energy
            period course summer plant opportunity term letter condition choice example paper
            able bad best better big black blue bright broad busy certain clean clear close cold common complete
            correct dark dead dear deep different difficult dry early easy empty entire equal fair false far fast
            fine firm flat free fresh full general glad good great green hard heavy high hot huge human important
            large last late least left legal little local long loose low main major many mean medical mental middle
            military modern more much national natural near necessary new nice normal old only open other own past
            personal physical plain political poor popular possible potential present pretty private proper public
            quick quiet ready real recent red regular right rich round safe same second serious several sharp short
            sick similar simple single slow small social soft solid special strong sudden sure sweet tall thick thin
            tiny total tough true usual various warm weak white whole wide wild wrong young
            about above across actually after again against ago ahead almost alone along already also always among
            anyway apart around away barely before behind below beside besides between beyond both clearly
            completely certainly directly down during each either else enough especially even ever exactly extremely
            fairly finally first forward fully further generally hardly here highly however instead just largely
            lately later less likely maybe merely mostly nearly never next normally nothing now obviously often once
            only otherwise overall perhaps possibly probably quickly quite rarely rather really recently relatively
            simply since slightly slowly somehow soon still suddenly then there therefore thus today together
            tomorrow too totally truly twice typically unfortunately until usually very well whatever whenever
            wherever whether while whom whose why yesterday yet
            able accept access account across act add address admit adopt affect afford agree allow announce answer
            appear apply approach argue arrive ask assume attack avoid base bear beat believe belong bit blow board
            boil borrow bother branch break burn call care carry cause check claim clean clear climb close collect
            combine compare complain concern confirm connect consider contain continue contribute cook copy cost
            count cover create cross cry deal decide declare deliver demand deny depend describe design destroy
            determine develop die discover discuss divide doubt draw dream dress drink drop earn enable encourage
            enjoy enter establish examine exist expand expect explain express extend face fail fill finish fit fix
            fold follow force found gather handle hang happen hate help hit hope hurt imagine improve include
            increase indicate inform insist intend introduce invite involve join jump kick kill knock laugh launch
            learn lie lift limit listen live load lock manage mark matter measure mention mind miss mix move name
            notice obtain occur offer open order own pass pick place plan play point pour prefer prepare press
            prevent produce promise protect prove provide pull push raise reach realize receive recognize record
            reduce refer reflect refuse regard relate release remain remember remove repeat replace reply report
            represent require rest return reveal ride ring roll rule save search seem select separate serve settle
            share shoot shout show shut sign sit skip smile solve sort sound spread stay stick stop store strike
            succeed suffer suggest suppose surprise survive suspect talk tell tend thank touch train travel treat
            trust try turn visit vote wait wake walk warn wash watch wish wonder worry yield
            """;

    /** Everyday vocabulary: colours, numbers, animals, food, nature, time and places. */
    static final String EVERYDAY = """
            brown yellow orange purple pink gray grey gold silver colour color shade
            zero one two three four five six seven eight nine ten eleven twelve twenty thirty forty fifty hundred
            thousand million billion half quarter double triple single pair dozen
            first second third fourth fifth last next previous
            fox dog cat animal bird fish horse cow pig sheep goat mouse rabbit bear wolf lion tiger monkey snake
            frog duck chicken egg milk bread cheese butter rice meat fruit apple orange banana lemon vegetable potato
            tomato salad soup sugar salt pepper coffee tea juice beer wine food meal breakfast lunch dinner kitchen
            sun moon star sky cloud rain snow wind storm fire ice river lake sea ocean mountain hill forest field
            garden flower grass leaf stone rock sand earth island beach weather summer winter spring autumn
            north south east west up down left right top bottom front back middle center edge corner inside outside
            second minute hour day week month year decade century today tonight tomorrow yesterday weekend noon
            midnight early late soon already sometimes always never often seldom
            hand finger arm leg foot knee head hair eye ear nose mouth tooth neck shoulder back chest stomach skin
            heart blood bone brain body shirt shoe hat coat dress pants sock glove belt bag box basket bottle cup glass
            plate bowl knife fork spoon bed chair table desk sofa lamp mirror clock picture wall floor roof door
            window stairs bathroom bedroom kitchen office shop store market bank hotel hospital station airport
            bridge church school library museum park street road path square village town city country
            car bus train plane ship boat bike truck taxi ticket journey trip flight
            happy sad angry afraid tired hungry thirsty sleepy funny lucky proud shy brave kind polite rude strange
            lazy clever stupid wise silly crazy lovely beautiful ugly cheap expensive heavy light empty full
            jump jumps jumped lazy quick quickly slow fast brown
            yes no maybe please thanks thank sorry hello hi goodbye welcome okay ok
            """;

    /** Words about code and computing, so comments and strings do not light up. */
    static final String TECHNICAL = """
            algorithm alias allocate annotation api app application args argument array assert async asynchronous
            attribute authentication authorization backend backup bean binary bit bitmap bool boolean boot bootstrap
            buffer bug build bundle byte cache callback cancel char charset checksum class classpath client clone
            cloud cluster codec command compile compiler component concurrent config configuration connection console
            constant constructor container context controller cookie cpu cursor database datagram datastore debug
            decode decoder default delegate dependency deploy deprecated deserialize desktop destructor dialog
            directory disk dispatch dns document domain download driver dynamic element enum environment error
            event exception executable execute executor export expression extension factory feature field filter
            firmware flag float folder framework frontend function gateway generic getter github global gradle
            graphics gui handler hash header heap hex hostname html http https icon identifier immutable implement
            implementation import index inheritance init initialize inline input install instance integer interface
            internal interpreter interrupt iterator jar java javadoc javascript jdk jni json jvm keyboard keyword
            lambda latency layout legacy library lifecycle linker linux listener literal localhost lock log logger
            login logout lookup loop macro malloc mapper markdown memory merge metadata method middleware migration
            mock modal module monitor mutable mutex namespace native network node null nullable object offset online
            opcode operand operator optional parameter parse parser patch path pattern payload performance pipeline
            pixel platform plugin pointer polymorphism pool popup port postfix prefix primitive private protocol
            proxy query queue random readonly recursion recursive refactor reference reflection regex registry
            render repository request resolve resource response rest runtime sandbox scalar schema scope script
            semaphore serialize server session setter shader shutdown signature singleton snapshot socket software
            source stack stacktrace startup static stdin stdout stream string struct stub subclass substring suffix
            superclass swing symbol sync synchronize syntax tab template terminal thread throwable timeout timestamp
            token toolkit toolbar trace transaction tuple typecast unicode unix unsigned update upload url user
            username utility utf uuid validate validator variable vector version virtual void web widget wildcard
            window wrapper xml yaml zip
            """;

    /** Contractions and other words with an apostrophe. */
    static final String CONTRACTIONS = """
            i'm you're he's she's it's we're they're i've you've we've they've i'll you'll he'll she'll we'll they'll
            i'd you'd he'd she'd we'd they'd isn't aren't wasn't weren't hasn't haven't hadn't doesn't don't didn't
            won't wouldn't shan't shouldn't can't couldn't mustn't mightn't needn't let's that's who's what's here's
            there's where's when's why's how's o'clock ma'am y'all
            """;

    /** Words that are only correct with a capital letter (names of things programmers write about). */
    static final String PROPER = """
            I Java Javadoc JavaScript Swing Windows Linux macOS Unix GitHub Maven Gradle Python Kotlin Unicode UTF
            Monday Tuesday Wednesday Thursday Friday Saturday Sunday January February March April May June July
            August September October November December English German French Spanish Romanian
            """;
}
