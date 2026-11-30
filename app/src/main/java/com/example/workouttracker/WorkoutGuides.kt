package com.example.workouttracker

import com.example.workouttracker.WorkoutEngine.ExerciseType

data class GuidePoint(val x: Int, val y: Int)

enum class GuideEquipment { FLOOR, WALL, CHAIR, BAR, BIKE, WATER, STEP }

data class GuideFrame(val label: String, val cue: String, val joints: List<GuidePoint>, val front: Boolean)

data class WorkoutGuide(
    val id: String,
    val title: String,
    val category: String,
    val camera: String,
    val equipment: GuideEquipment,
    val tip: String,
    val frames: List<GuideFrame>,
    val exercise: ExerciseType? = null,
    val cardio: CardioWorkoutType? = null
)

object WorkoutGuides {
    private const val LOWER = "Lower body"
    private const val UPPER = "Upper body"
    private const val CORE = "Core"
    private const val CARDIO = "Cardio"
    private const val SIDE = "Side view"
    private const val FRONT = "Front view"
    private const val ANGLED = "Angled side view"

    // Side drawings list the head, shoulder, elbow, wrist, hip, knee and ankle.
    // An optional four points show the far elbow, wrist, knee and ankle.
    private fun side(label: String, cue: String, points: String): GuideFrame {
        val p = parsePoints(points)
        fun behind(index: Int) = p[index].let { GuidePoint(it.x - 3, it.y) }
        val far = if (p.size == 11) p.subList(7, 11) else listOf(behind(2), behind(3), behind(5), behind(6))
        return GuideFrame(label, cue, listOf(p[0], p[1], behind(1), p[2], far[0], p[3], far[1],
            p[4], behind(4), p[5], far[2], p[6], far[3]), front = false)
    }

    // Front drawings list the head followed by left and right shoulders, elbows, wrists, hips, knees and ankles.
    private fun front(label: String, cue: String, joints: String) = GuideFrame(label, cue, parsePoints(joints), front = true)

    private fun parsePoints(value: String): List<GuidePoint> = value.split(' ').map {
        val (x, y) = it.split(',')
        GuidePoint(x.toInt(), y.toInt())
    }

    private fun exercise(type: ExerciseType, title: String, category: String, camera: String,
                         tip: String, vararg frames: GuideFrame, equipment: GuideEquipment = GuideEquipment.FLOOR) =
        WorkoutGuide(type.name.lowercase(), title, category, camera, equipment, tip, frames.toList(), exercise = type)

    private fun activity(id: String, title: String, tip: String, vararg frames: GuideFrame,
                         type: CardioWorkoutType? = null, equipment: GuideEquipment = GuideEquipment.FLOOR) =
        WorkoutGuide(id, title, CARDIO, if (type == null) "Manual logging" else "Phone-based tracking",
            equipment, tip, frames.toList(), cardio = type)

    private val standing = "51,16 49,31 48,47 48,61 48,55 48,72 48,88"
    private val plank = "72,42 65,48 67,66 68,86 48,59 32,72 17,86"
    private val tabletop = "73,44 65,53 65,70 65,87 42,55 42,87 28,87"
    private val frontStand = "50,17 41,31 59,31 39,46 61,46 38,61 62,61 44,55 56,55 43,72 57,72 42,88 58,88"

    private fun curl(type: ExerciseType, title: String, arm: String) =
        exercise(type, title, UPPER, ANGLED, "Keep your elbow beside your ribs and lower the weight slowly.",
            side("Arm low", "Start with your $arm arm down and your palm turned forward.", standing),
            side("Curl", "Bend your $arm elbow and lift your hand toward your shoulder.",
                "51,16 49,31 48,48 62,35 48,55 48,72 48,88"))

    val all = listOf(
        exercise(ExerciseType.PUSHUP, "Push-ups", UPPER, SIDE, "Keep your head, hips and heels in a long line.",
            side("Start high", "Place your hands below your shoulders and straighten your arms.", plank),
            side("Lower and press", "Bend your elbows and lower your chest. Press back to the start.",
                "75,70 65,73 55,79 66,87 48,77 32,81 17,87")),
        exercise(ExerciseType.SQUAT, "Squats", LOWER, ANGLED, "Let your knees follow the direction of your toes and keep your heels down.",
            side("Stand tall", "Set your feet about shoulder-width apart.", standing),
            side("Sit your hips back", "Bend your hips and knees, then stand back up.",
                "61,35 55,48 67,54 77,53 39,67 59,70 54,88")),
        exercise(ExerciseType.LUNGES, "Forward lunges", LOWER, ANGLED, "Keep your front foot planted and use a step length you can control.",
            side("Stand tall", "Start with both feet under your hips.", standing),
            side("Step and lower", "Step forward, bend both knees, then step back.",
                "54,31 52,43 53,56 54,65 51,63 67,67 69,88 50,56 51,66 37,84 24,88")),
        curl(ExerciseType.BICEP_LEFT, "Left bicep curls", "left"),
        curl(ExerciseType.BICEP_RIGHT, "Right bicep curls", "right"),
        exercise(ExerciseType.SHOULDER_PRESS, "Shoulder press", UPPER, FRONT, "Keep your ribs over your hips as the arms go overhead.",
            front("Hands at shoulder height", "Start with elbows bent and wrists above them.",
                "50,19 40,33 60,33 26,43 74,43 25,28 75,28 44,56 56,56 44,72 56,72 43,88 57,88"),
            front("Press overhead", "Press up, then lower to shoulder height.",
                "50,22 41,36 59,36 34,22 66,22 35,7 65,7 44,57 56,57 44,73 56,73 43,88 57,88")),
        exercise(ExerciseType.JUMPING_JACKS, "Jumping jacks", CARDIO, FRONT, "Land softly with knees slightly bent. Choose step jacks for a no-jump version.",
            front("Feet in", "Stand with feet close and arms by your sides.", frontStand),
            front("Jump out", "Jump your feet apart as both arms rise. Jump back in.",
                "50,20 41,34 59,34 31,24 69,24 25,9 75,9 44,56 56,56 32,73 68,73 23,88 77,88")),
        exercise(ExerciseType.PULLUP, "Pull-ups", UPPER, FRONT, "Use a fixed bar, and lower under control without swinging.",
            front("Hang", "Grip the bar and begin with arms extended.",
                "50,45 41,57 59,57 34,35 66,35 30,13 70,13 45,72 55,72 45,82 55,82 44,89 56,89"),
            front("Pull up", "Pull your elbows down until your chin clears the bar, then lower.",
                "50,9 42,24 58,24 30,40 70,40 30,13 70,13 45,52 55,52 45,69 55,69 44,86 56,86"),
            equipment = GuideEquipment.BAR),
        exercise(ExerciseType.LATERAL_RAISES, "Lateral raises", UPPER, FRONT, "Use a light load and keep a small bend at the elbows.",
            front("Arms low", "Stand tall with your arms relaxed by your sides.", frontStand),
            front("Raise to the sides", "Raise your arms toward shoulder height and lower slowly.",
                "50,17 41,31 59,31 27,34 73,34 13,33 87,33 44,55 56,55 43,72 57,72 42,88 58,88")),
        exercise(ExerciseType.GLUTE_BRIDGES, "Glute bridges", LOWER, SIDE, "Lift from the hips and keep your ribs from flaring.",
            side("Lie back", "Bend your knees and plant your feet close to your hips.",
                "20,78 30,82 39,83 50,83 49,84 67,61 79,88"),
            side("Lift your hips", "Press through your feet until shoulders, hips and knees line up. Lower slowly.",
                "20,78 30,82 39,84 50,86 50,69 67,61 79,88")),
        exercise(ExerciseType.CRUNCHES, "Crunches", CORE, SIDE, "Keep a little space under your chin and let your hands guide you gently.",
            side("Lie back", "Bend your knees and keep your feet on the floor.",
                "20,79 30,83 27,70 16,75 49,84 67,61 79,88"),
            side("Curl up", "Lift your shoulder blades slightly, pause, then lower.",
                "26,60 34,71 32,59 23,58 49,84 67,61 79,88")),
        exercise(ExerciseType.TRICEP_DIPS, "Bench triceps dips", UPPER, SIDE, "Use a stable bench and limit the depth to a comfortable shoulder range.",
            side("Arms straight", "Put your hands on the edge, feet down and hips just in front.",
                "56,26 55,39 50,50 47,61 55,61 68,70 76,88"),
            side("Lower and press", "Bend your elbows as your hips lower. Press back to the start.",
                "56,36 55,49 44,47 47,61 55,73 68,72 76,88"),
            equipment = GuideEquipment.CHAIR),
        exercise(ExerciseType.HIGH_KNEES, "High knees", CARDIO, FRONT, "Stay tall and land lightly. You can start at marching pace.",
            front("Start tall", "Start with feet under your hips.", frontStand),
            front("Drive one knee", "Lift a knee toward hip height, lower it and alternate.",
                "50,17 41,31 59,31 36,47 66,41 34,61 59,29 44,55 56,55 34,53 58,73 42,67 58,88")),
        exercise(ExerciseType.LEG_RAISES, "Lying leg raises", CORE, SIDE, "Lower only as far as you can keep your lower back steady.",
            side("Legs low", "Lie on your back with your legs together.",
                "18,78 28,82 37,85 46,86 48,83 66,83 85,83"),
            side("Lift and lower", "Lift your legs together with soft knees, then lower slowly.",
                "18,78 28,82 37,85 46,86 48,83 61,65 70,46")),
        exercise(ExerciseType.PLANK, "Forearm plank", CORE, SIDE, "Breathe normally and keep a straight line from shoulders to ankles.",
            side("Set your forearms", "Place your elbows under your shoulders, toes on the floor.",
                "73,63 66,65 64,86 77,86 47,75 30,86 15,88"),
            side("Hold steady", "Raise your knees and hold with hips in line with your torso.",
                "73,58 66,61 64,86 77,86 46,67 30,77 15,88")),
        exercise(ExerciseType.BURPEES, "Burpees", CARDIO, SIDE, "Move at a pace you can control. Step the feet back if you prefer less impact.",
            side("Hands down", "Bend and put both hands on the floor.",
                "72,44 64,53 67,67 69,87 46,58 54,72 45,88"),
            side("Feet back", "Move both feet back to a high plank.", plank),
            side("Stand and reach", "Bring your feet toward your hands, then stand and reach overhead.",
                "51,27 49,39 50,22 52,8 48,58 48,72 48,88")),
        exercise(ExerciseType.MOUNTAIN_CLIMBERS, "Mountain climbers", CARDIO, SIDE, "Keep your shoulders over your hands and your hips steady.",
            side("Start in high plank", "Place your hands under your shoulders and extend both legs.", plank),
            side("Drive one knee", "Bring one knee toward your chest, return it and alternate legs.",
                "72,42 65,48 67,66 68,86 48,59 57,67 40,82 64,66 65,86 32,72 17,86")),
        exercise(ExerciseType.RUSSIAN_TWISTS, "Russian twists", CORE, FRONT, "Keep your heels down for support and let your chest turn with your hands.",
            front("Find your balance", "Sit with bent knees and lean back slightly.",
                "50,24 41,38 59,38 38,49 62,49 48,52 52,52 44,62 56,62 40,69 60,69 38,87 62,87"),
            front("Turn side to side", "Rotate left, return through the center and rotate right.",
                "47,25 38,40 55,37 29,48 46,48 27,56 32,54 44,62 56,62 40,69 60,69 38,87 62,87")),
        exercise(ExerciseType.CALF_RAISES, "Calf raises", LOWER, SIDE, "Use a countertop for balance if necessary. Control the lowering.",
            side("Feet flat", "Stand tall with your weight even across both feet.", standing),
            side("Lift both heels", "Rise onto the balls of your feet, then lower your heels.",
                "51,10 49,25 48,41 48,55 48,49 48,66 51,81")),
        exercise(ExerciseType.ROMANIAN_DEADLIFT, "Romanian deadlifts", LOWER, SIDE, "Keep any weights close to your legs and use a controlled range.",
            side("Stand tall", "Soften your knees with your hands in front of your thighs.",
                "51,16 49,31 52,45 53,60 48,55 48,72 48,88"),
            side("Hinge and return", "Send your hips back, keep your back long, then stand.",
                "72,37 62,43 62,57 62,73 41,56 46,72 48,88")),
        exercise(ExerciseType.BENT_OVER_ROW, "Bent-over rows", UPPER, SIDE, "Keep your torso steady through both parts of the rep.",
            side("Hinge and extend", "Hinge at the hips and let your arms hang.",
                "72,35 61,44 61,58 61,73 41,56 46,72 48,88"),
            side("Row toward your ribs", "Pull your elbows back, then lower your hands.",
                "72,35 61,44 49,46 49,61 41,56 46,72 48,88")),
        exercise(ExerciseType.FRONT_RAISES, "Front raises", UPPER, SIDE, "Keep your torso still and your elbows soft.",
            side("Arms low", "Begin with arms down and palms facing your thighs.", standing),
            side("Raise to the front", "Raise your arms toward shoulder height, then lower slowly.",
                "51,16 49,31 65,33 79,33 48,55 48,72 48,88")),
        exercise(ExerciseType.WALL_SIT, "Wall sit", LOWER, SIDE, "Keep your feet flat and use a depth you can hold while breathing normally.",
            side("Set up at the wall", "Stand with your back against the wall and feet slightly forward.",
                "35,16 31,31 34,47 37,61 33,55 40,72 47,88"),
            side("Hold", "Slide down into a seated position and hold it.",
                "34,28 30,43 37,53 47,57 32,63 56,63 56,88"),
            equipment = GuideEquipment.WALL),
        exercise(ExerciseType.SIDE_LUNGES, "Side lunges", LOWER, FRONT, "Sit back over the bent leg while keeping the other leg long.",
            front("Start centered", "Begin with feet under your hips and look forward.", frontStand),
            front("Step to the side", "Bend the stepping knee, push back to center and change sides.",
                "38,30 29,44 47,44 22,56 53,55 19,63 58,62 32,62 46,62 22,70 62,75 18,88 76,88")),
        exercise(ExerciseType.DONKEY_KICKS, "Donkey kicks", LOWER, "Angled side view",
            "Keep your pelvis level. Angle the phone so both knees are visible.",
            side("Hands and knees", "Place hands under shoulders and knees under hips.", tabletop),
            side("Lift a bent leg", "Drive one heel up with the knee bent. Lower and repeat.",
                "73,44 65,53 65,70 65,87 42,55 26,54 26,38 64,69 64,87 42,87 28,87")),
        exercise(ExerciseType.STANDING_SIDE_BENDS, "Standing side bends", CORE, FRONT, "Keep your hips level and bend in the plane of your shoulders.",
            front("Stand tall", "Set both feet firmly and relax your shoulders.", frontStand),
            front("Bend sideways", "Reach toward one knee, then return upright.",
                "37,22 29,35 48,27 26,51 53,43 25,68 57,53 44,55 56,55 43,72 57,72 42,88 58,88")),
        exercise(ExerciseType.STEP_JACKS, "Step jacks", CARDIO, FRONT, "Keep one foot planted and alternate the foot that steps out.",
            front("Feet in", "Stand with feet close and your arms by your sides.", frontStand),
            front("Step out and reach", "Step one foot out as both arms rise, then bring it back.",
                "50,20 41,34 59,34 30,24 70,24 24,9 76,9 44,56 56,56 32,73 57,73 23,88 58,88")),
        exercise(ExerciseType.SIT_TO_STAND, "Chair sit-to-stand", LOWER, SIDE, "Use a stable chair without wheels. Sit back down under control.",
            side("Sit with feet flat", "Sit near the front of the chair with feet planted.",
                "48,30 46,44 55,53 67,54 46,62 65,64 65,88"),
            side("Stand and return", "Lean forward, push through your feet, then sit back down.",
                "61,15 59,30 59,47 60,60 59,55 62,72 65,88"),
            equipment = GuideEquipment.CHAIR),
        exercise(ExerciseType.HAMSTRING_CURLS, "Standing hamstring curls", LOWER, SIDE, "Use a stable support if you need balance and keep the moving knee under your hip.",
            side("Stand tall", "Start with both feet on the floor.", standing),
            side("Curl the heel back", "Bend one knee to lift the heel, then lower.",
                "51,16 49,31 48,47 48,61 48,55 48,72 32,65 45,47 45,61 47,72 47,88")),
        exercise(ExerciseType.HIP_ABDUCTIONS, "Standing hip abductions", LOWER, FRONT, "Keep your toes facing forward and use a steady support if needed.",
            front("Stand evenly", "Begin with your feet under your hips.", frontStand),
            front("Lift one leg out", "Move a straight leg sideways while your hips stay level. Lower to return.",
                "50,17 41,31 59,31 39,46 62,46 38,61 63,61 44,55 56,55 34,69 57,72 24,82 58,88")),
        exercise(ExerciseType.OVERHEAD_TRICEPS_EXTENSIONS, "Overhead triceps extensions", UPPER, SIDE,
            "Keep your upper arms near your head and avoid arching your back.",
            side("Elbows bent", "Reach overhead with upper arms lifted and hands behind your head.",
                "51,26 49,39 49,20 36,28 48,57 48,74 48,88"),
            side("Elbows straight", "Straighten your arms overhead, then bend your elbows to return.",
                "51,26 49,39 49,21 49,7 48,57 48,74 48,88")),
        activity("walking", "Walking", "Use a comfortable stride and let your arms swing naturally.",
            side("Step forward", "Stand tall and place each foot under control.",
                "53,16 51,31 45,45 41,59 48,55 60,71 71,88 54,44 61,52 42,73 32,88"),
            side("Shift and repeat", "Shift your weight as the other foot comes forward.",
                "53,16 51,31 55,45 61,57 48,55 43,72 35,88 45,45 41,59 59,72 70,88"),
            type = CardioWorkoutType.WALKING),
        activity("running", "Running", "Keep steps light and choose a pace you can sustain.",
            side("Drive forward", "Lean slightly from the ankles and let your arms swing.",
                "56,19 52,34 46,47 55,46 48,56 66,63 66,82 63,42 69,38 37,72 29,83"),
            side("Land and change legs", "Aim to land comfortably under your body and repeat.",
                "56,19 52,34 63,42 69,39 48,56 37,71 27,74 45,47 54,45 50,71 49,88"),
            type = CardioWorkoutType.RUNNING),
        activity("cycling", "Cycling", "Set the saddle so your knee stays slightly bent at the bottom of a pedal stroke.",
            side("Set up on the bike", "Sit steadily with relaxed shoulders and soft elbows.",
                "61,25 56,40 63,49 70,54 42,55 55,62 50,76 60,50 70,54 40,69 49,72"),
            side("Pedal smoothly", "Keep the motion even through each turn.",
                "61,25 56,40 63,49 70,54 42,55 42,68 51,75 60,50 70,54 55,62 52,68"),
            equipment = GuideEquipment.BIKE),
        activity("swimming", "Swimming (front crawl)", "Use a supervised pool if you’re new to swimming. Practice breathing to the side.",
            side("Reach forward", "Keep your body long and extend one arm forward.",
                "68,45 58,49 71,48 85,48 42,52 29,53 16,56 48,56 36,58 28,57 17,54"),
            side("Pull and recover", "Pull one arm through the water as the other recovers. Use a gentle flutter kick.",
                "68,45 58,49 64,64 50,67 42,52 29,56 16,57 53,38 70,46 27,50 17,49"),
            equipment = GuideEquipment.WATER)
    )

    private val byId = all.associateBy { it.id }
    private val forExercise = all.mapNotNull { guide -> guide.exercise?.let { it to guide } }.toMap()

    fun find(id: String) = byId[id]
    fun forType(exercise: ExerciseType) = forExercise[exercise]
    fun forName(name: String): WorkoutGuide? {
        val key = exerciseKey(name)
        return all.firstOrNull { exerciseKey(it.title) == key || exerciseKey(it.id) == key } ?: when (key) {
            "lunge" -> forExercise[ExerciseType.LUNGES]
            "tricepdip" -> forExercise[ExerciseType.TRICEP_DIPS]
            "swimming" -> byId["swimming"]
            else -> null
        }
    }
}
